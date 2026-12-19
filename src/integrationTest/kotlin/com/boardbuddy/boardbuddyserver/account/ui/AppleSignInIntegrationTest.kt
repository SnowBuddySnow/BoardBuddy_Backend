package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountDeletionService
import com.boardbuddy.boardbuddyserver.account.application.AppleSignInTokenService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationResolution
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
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
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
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
import java.time.LocalDateTime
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
        @Volatile private var revokeDown = false
        private val apple: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val form = exchange.requestBody.readAllBytes().toString(Charsets.UTF_8).split('&').filter { it.isNotEmpty() }
                    .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
                requests += exchange.requestURI.path to form
                val code = form["code"]
                val (status, body) = when {
                    exchange.requestURI.path == "/auth/revoke" && revokeDown -> 503 to "{}"
                    exchange.requestURI.path != "/auth/token" -> 200 to "{}"
                    code == "apple-rejects" -> 400 to """{"error":"invalid_grant"}"""
                    code == "apple-down" -> 500 to "{}"
                    else -> 200 to """{"refresh_token":"apple-refresh-$code","id_token":"exchanged-$code"}"""
                }
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, body.length.toLong())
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
    @MockitoBean private lateinit var phoneSender: PhoneVerificationSender
    @Autowired private lateinit var phoneVerification: PhoneVerificationService
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var socialIdentities: SocialIdentityRepository
    @Autowired private lateinit var phoneIdentities: VerifiedPhoneIdentityRepository

    @Autowired private lateinit var appleTokens: AppleSignInTokenService
    @Autowired private lateinit var clock: java.time.Clock

    @BeforeEach fun clear() {
        requests.clear()
        revokeDown = false
    }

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

    /** Apple confirms the code: its exchanged ID token names [subject]. */
    private fun appleConfirms(code: String, subject: String) = appleSays("exchanged-$code", subject, null)

    private fun accountsFor(subject: String) = jdbc.queryForObject(
        "SELECT COUNT(*) FROM social_identities WHERE provider='APPLE' AND provider_user_id=?", Int::class.java, subject
    )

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
        // A client whose tokens the server would refuse (a web Services ID missing from the audiences) is told so.
        mockMvc.perform(get("/api/auth/social/apple/config").param("clientId", CLIENT_ID)).andExpect(jsonPath("$.data.enabled").value(true))
        mockMvc.perform(get("/api/auth/social/apple/config").param("clientId", "kr.boardbuddy.web")).andExpect(jsonPath("$.data.enabled").value(false))

        val nonce = issueNonce()
        appleSays("token-1", "001111.apple.0001", nonce)
        appleConfirms("code-1", "001111.apple.0001")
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
    fun aWebCodeIsExchangedWithItsRedirectUriAndAMalformedOneIsRefused() {
        requests.clear()
        val first = issueNonce()
        appleSays("token-web-1", "003333.apple.0003", first)
        appleConfirms("web-code-1", "003333.apple.0003")
        signIn("token-web-1", first, code = "web-code-1", redirectUri = "https://www.boardbuddy.kr/").andExpect(status().isCreated)
        assertThat(requests.single().second["redirect_uri"]).isEqualTo("https://www.boardbuddy.kr/")

        requests.clear()
        val second = issueNonce()
        appleSays("token-web-2", "003333.apple.0003", second)
        signIn("token-web-2", second, code = "web-code-2", redirectUri = "http://evil.example/").andExpect(status().isBadRequest)
        assertThat(requests).isEmpty()
    }

    @Test
    fun nobodyIsSignedInUnlessAppleConfirmsTheCodeForTheSameUser() {
        val subject = "005555.apple.0005"

        // No code.
        val first = issueNonce()
        appleSays("token-5a", subject, first)
        signIn("token-5a", first).andExpect(status().isBadRequest)

        // Apple refuses the code, or is down.
        val second = issueNonce()
        appleSays("token-5b", subject, second)
        signIn("token-5b", second, code = "apple-rejects").andExpect(status().isBadRequest)
        val third = issueNonce()
        appleSays("token-5c", subject, third)
        signIn("token-5c", third, code = "apple-down").andExpect(status().isServiceUnavailable)

        // The code belongs to another Apple user.
        val fourth = issueNonce()
        appleSays("token-5d", subject, fourth)
        appleConfirms("someone-elses-code", "006666.apple.0006")
        signIn("token-5d", fourth, code = "someone-elses-code").andExpect(status().isBadRequest)

        assertThat(accountsFor(subject)).isZero()
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM apple_sign_in_tokens WHERE refresh_token LIKE 'apple-refresh-someone%'", Int::class.java)).isZero()
    }

    @Test
    fun appleTokensFollowAPhoneMergeAndAreRevokedWhenTheMergedAccountIsDeleted() {
        val existing = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        socialIdentities.saveAndFlush(SocialIdentity(account = existing, provider = SocialLoginProvider.KAKAO, providerUserId = "kakao-merge-target"))
        phoneIdentities.saveAndFlush(VerifiedPhoneIdentity(account = existing, normalizedPhoneNumber = "+821077778888", verifiedAt = LocalDateTime.now()))

        val nonce = issueNonce()
        appleSays("token-7", "007777.apple.0007", nonce)
        appleConfirms("code-7", "007777.apple.0007")
        val pendingId = JsonPath.read<Number>(
            signIn("token-7", nonce, code = "code-7").andExpect(status().isCreated).andReturn().response.contentAsString,
            "$.data.accountId"
        ).toLong()

        var sentCode: String? = null
        doAnswer { sentCode = it.getArgument(1); null }.whenever(phoneSender).sendVerificationCode(any(), any())
        val started = phoneVerification.start(pendingId, "010-7777-8888")
        val merged = phoneVerification.confirm(pendingId, started.challengeId, sentCode)
        assertThat(merged.resolution).isEqualTo(PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT)
        assertThat(merged.accountId).isEqualTo(existing.id)
        assertThat(jdbc.queryForObject("SELECT refresh_token FROM apple_sign_in_tokens WHERE account_id=?", String::class.java, existing.id))
            .isEqualTo("apple-refresh-code-7")

        requests.clear()
        accountDeletion.deleteForFreshSignup(existing.id!!)
        assertThat(requests.single { it.first == "/auth/revoke" }.second["token"]).isEqualTo("apple-refresh-code-7")
    }

    @Test
    fun aRevocationThatFailsAfterDeletionIsKeptAndRetriedUntilAppleConfirms() {
        val nonce = issueNonce()
        appleSays("token-8", "008888.apple.0008", nonce)
        appleConfirms("code-8", "008888.apple.0008")
        val accountId = JsonPath.read<Number>(
            signIn("token-8", nonce, code = "code-8").andExpect(status().isCreated).andReturn().response.contentAsString,
            "$.data.accountId"
        ).toLong()

        // Apple is down when the account is deleted: the deletion still completes and the token is queued.
        revokeDown = true
        requests.clear()
        accountDeletion.deleteForFreshSignup(accountId)
        assertThat(requests.single().first).isEqualTo("/auth/revoke")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM apple_sign_in_tokens WHERE account_id=?", Int::class.java, accountId)).isZero()
        val queued = jdbc.queryForMap("SELECT id, refresh_token, attempts, next_attempt_at FROM apple_sign_in_revocations WHERE refresh_token=?", "apple-refresh-code-8")
        assertThat(queued["attempts"]).isEqualTo(1)
        assertThat(queued["next_attempt_at"] as LocalDateTime).isAfter(LocalDateTime.now(clock).plusMinutes(10))

        // Not due yet: the retry job leaves it alone.
        requests.clear()
        appleTokens.revokeDue()
        assertThat(requests).isEmpty()

        // Once due and Apple is back, the retry revokes it and removes the queued token.
        revokeDown = false
        jdbc.update("UPDATE apple_sign_in_revocations SET next_attempt_at = ? WHERE id = ?", LocalDateTime.now(clock).minusMinutes(1), queued["id"])
        appleTokens.revokeDue()
        assertThat(requests.single().second["token"]).isEqualTo("apple-refresh-code-8")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM apple_sign_in_revocations WHERE id=?", Int::class.java, queued["id"])).isZero()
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
