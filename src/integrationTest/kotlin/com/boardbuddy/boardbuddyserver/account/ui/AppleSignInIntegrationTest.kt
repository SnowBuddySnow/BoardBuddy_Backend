package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountDeletionService
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleIdentityTokenVerifier
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.jayway.jsonpath.JsonPath
import com.sun.net.httpserver.HttpServer
import io.jsonwebtoken.Jwts
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** Sign in with Apple end to end against MySQL, with Apple's token and revoke endpoints stood in locally. */
@SpringBootTest(properties = ["boardbuddy.feature-flags.environment=staging", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class AppleSignInIntegrationTest {

    companion object {
        private const val CLIENT_ID = "kr.boardbuddy.app"
        private val mysql = IntegrationMySql("apple_sign_in")
        private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        private val requests = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
        private val apple: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val form = exchange.requestBody.readAllBytes().toString(Charsets.UTF_8).split('&').filter { it.isNotEmpty() }
                    .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
                requests += exchange.requestURI.path to form
                val body = if (exchange.requestURI.path == "/auth/token") """{"refresh_token":"apple-refresh-${form["code"]}"}""" else "{}"
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.length.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            mysql.register(registry)
            val base = "http://127.0.0.1:${apple.address.port}"
            registry.add("boardbuddy.auth.apple.audiences") { CLIENT_ID }
            registry.add("boardbuddy.auth.apple.team-id") { "TEAM123456" }
            registry.add("boardbuddy.auth.apple.key-id") { "KEY1234567" }
            registry.add("boardbuddy.auth.apple.private-key") {
                "-----BEGIN PRIVATE KEY-----\\n" + Base64.getEncoder().encodeToString(keys.private.encoded) + "\\n-----END PRIVATE KEY-----"
            }
            registry.add("boardbuddy.auth.apple.token-uri") { "$base/auth/token" }
            registry.add("boardbuddy.auth.apple.revoke-uri") { "$base/auth/revoke" }
        }
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flags: FeatureFlags
    @Autowired private lateinit var accountDeletion: AccountDeletionService
    @MockitoBean private lateinit var verifier: AppleIdentityTokenVerifier

    @BeforeEach fun clear() = requests.clear()

    @AfterEach fun resetFlag() {
        jdbc.update("DELETE FROM feature_flags WHERE flag_key=?", ReleaseFlags.APPLE_SIGN_IN)
        flags.cache.expire()
    }

    private fun issueNonce(): String = JsonPath.read(
        mockMvc.perform(post("/api/auth/social/apple/nonce")).andExpect(status().isOk).andReturn().response.contentAsString,
        "$.data.nonce"
    )

    private fun appleSays(token: String, subject: String, nonceClaim: String?) {
        whenever(verifier.verifyIdentity(token)).thenReturn(
            AppleIdentity(OAuthProviderUserInfo(SocialLoginProvider.APPLE, subject, null, null), CLIENT_ID, nonceClaim)
        )
    }

    private fun signIn(token: String, nonce: String?, code: String? = null, redirectUri: String? = null) = mockMvc.perform(
        post("/api/auth/social/apple/token").contentType(MediaType.APPLICATION_JSON).content(
            buildString {
                append("""{"identityToken":"$token"""")
                if (nonce != null) append(""","nonce":"$nonce"""")
                if (code != null) append(""","authorizationCode":"$code"""")
                if (redirectUri != null) append(""","redirectUri":"$redirectUri"""")
                append("}")
            }
        )
    )

    @Test
    fun aNonceBoundTokenSignsInOnceAndDeletionRevokesTheAppleToken() {
        mockMvc.perform(get("/api/auth/social/apple/config")).andExpect(jsonPath("$.data.enabled").value(true))

        val nonce = issueNonce()
        appleSays("token-1", "001111.apple.0001", nonce)
        val accountId = JsonPath.read<Number>(
            signIn("token-1", nonce, code = "code-1")
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.data.provider").value("APPLE"))
                .andReturn().response.contentAsString,
            "$.data.accountId"
        ).toLong()

        // The code was exchanged with a client secret signed by our key for this client ID.
        val (path, form) = requests.single()
        assertThat(path).isEqualTo("/auth/token")
        assertThat(form["code"]).isEqualTo("code-1")
        // A native code carries no redirect URI.
        assertThat(form).doesNotContainKey("redirect_uri")
        val secret = Jwts.parser().verifyWith(keys.public).build().parseSignedClaims(form["client_secret"]).payload
        assertThat(secret.issuer).isEqualTo("TEAM123456")
        assertThat(secret.subject).isEqualTo(CLIENT_ID)
        assertThat(jdbc.queryForObject("SELECT refresh_token FROM apple_sign_in_tokens WHERE account_id=?", String::class.java, accountId))
            .isEqualTo("apple-refresh-code-1")

        // The same token and nonce cannot open a second session.
        signIn("token-1", nonce, code = "code-1").andExpect(status().isBadRequest)

        // Deleting the account revokes the Apple authorization after the deletion commits.
        requests.clear()
        accountDeletion.deleteForFreshSignup(accountId)
        val (revokePath, revokeForm) = requests.single()
        assertThat(revokePath).isEqualTo("/auth/revoke")
        assertThat(revokeForm["token"]).isEqualTo("apple-refresh-code-1")
        assertThat(revokeForm["client_id"]).isEqualTo(CLIENT_ID)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM apple_sign_in_tokens WHERE account_id=?", Int::class.java, accountId)).isZero()
    }

    @Test
    fun aWebCodeIsExchangedWithItsRedirectUriAndAMalformedOneIsDropped() {
        requests.clear()
        val first = issueNonce()
        appleSays("token-web-1", "003333.apple.0003", first)
        signIn("token-web-1", first, code = "web-code-1", redirectUri = "https://www.boardbuddy.kr/").andExpect(status().isCreated)
        assertThat(requests.single().second["redirect_uri"]).isEqualTo("https://www.boardbuddy.kr/")

        requests.clear()
        val second = issueNonce()
        appleSays("token-web-2", "003333.apple.0003", second)
        signIn("token-web-2", second, code = "web-code-2", redirectUri = "http://evil.example/").andExpect(status().is2xxSuccessful)
        assertThat(requests.single().second).doesNotContainKey("redirect_uri")
    }

    @Test
    fun tokensWithoutOurNonceOrWithAForgedNonceAreRefused() {
        val nonce = issueNonce()
        appleSays("token-2", "002222.apple.0002", "a-different-nonce")
        signIn("token-2", nonce).andExpect(status().isBadRequest)
        signIn("token-2", null).andExpect(status().isBadRequest)

        val forged = nonce.substringBefore('.') + ".AAAA"
        appleSays("token-3", "003333.apple.0003", forged)
        signIn("token-3", forged).andExpect(status().isBadRequest)
        assertThat(requests).isEmpty()
    }

    @Test
    fun everythingIsHiddenWhileTheFlagIsOff() {
        jdbc.update("INSERT INTO feature_flags (flag_key,enabled) VALUES (?,false)", ReleaseFlags.APPLE_SIGN_IN)
        flags.cache.expire()

        mockMvc.perform(get("/api/auth/social/apple/config")).andExpect(jsonPath("$.data.enabled").value(false))
        mockMvc.perform(post("/api/auth/social/apple/nonce")).andExpect(status().isNotFound)
        appleSays("token-4", "004444.apple.0004", "anything")
        signIn("token-4", "anything").andExpect(status().isNotFound)
    }
}
