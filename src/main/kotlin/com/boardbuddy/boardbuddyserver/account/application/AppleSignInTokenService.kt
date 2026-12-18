package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import io.jsonwebtoken.Jwts
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.time.LocalDateTime
import java.util.Base64
import java.util.Date

/**
 * Keeps what account deletion needs to revoke a Sign in with Apple authorization (App Store
 * guideline 5.1.1(v)): at sign-in the app's one-time authorization code is exchanged for an Apple
 * refresh token, and on deletion that token is revoked.
 *
 * Both calls are best effort. A failed exchange must not block sign-in, and a failed revocation must
 * not block deletion; both are logged without token values.
 */
@Service
class AppleSignInTokenService(
    authProperties: FoundationAuthProperties,
    private val store: AppleSignInStore,
    private val webClientBuilder: WebClient.Builder,
    private val clock: Clock
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val apple = authProperties.apple
    private val signingKey: PrivateKey? by lazy { apple.privateKey?.takeIf { apple.canRevoke }?.let(::parsePrivateKey) }

    /**
     * Exchanges [authorizationCode] for a refresh token and stores it. Returns whether one was stored.
     * Codes from the web (Sign in with Apple JS) are bound to the redirect URI the page authorized
     * with, so Apple needs it back; native codes have none. A wrong URI only fails this exchange.
     */
    fun storeFromAuthorizationCode(accountId: Long, clientId: String, authorizationCode: String?, redirectUri: String? = null): Boolean {
        val code = authorizationCode?.trim()?.takeIf { it.isNotEmpty() && it.length <= 1024 } ?: return false
        val redirect = redirectUri?.trim()?.takeIf { it.length <= 512 && WEB_REDIRECT.matches(it) }
        val key = signingKey ?: run {
            log.warn("Apple revocation key is not configured; account deletion cannot revoke this Apple sign-in")
            return false
        }
        return try {
            val form = mutableMapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret(clientId, key),
                "code" to code,
                "grant_type" to "authorization_code"
            )
            if (redirect != null) form["redirect_uri"] = redirect
            val response = post(apple.tokenUri, form)
            val refreshToken = (response?.get("refresh_token") as? String)?.takeIf { it.isNotBlank() && it.length <= 512 }
            if (refreshToken == null) {
                log.warn("Apple token exchange returned no refresh token")
                return false
            }
            store.saveToken(accountId, clientId, refreshToken, LocalDateTime.now(clock))
            true
        } catch (ex: RuntimeException) {
            log.warn("Apple token exchange failed: {}", ex.javaClass.simpleName)
            false
        }
    }

    /**
     * Removes the account's Apple tokens in the current transaction and revokes them with Apple once it
     * commits, so a rolled-back deletion leaves the Apple authorization intact.
     */
    fun revokeOnErasure(accountId: Long) {
        val tokens = store.takeTokens(accountId)
        if (tokens.isEmpty()) return
        val revokeAll = { tokens.forEach { revoke(it.clientId, it.refreshToken) } }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() = revokeAll()
            })
        } else {
            revokeAll()
        }
    }

    private fun revoke(clientId: String, refreshToken: String) {
        val key = signingKey ?: run {
            log.warn("Apple revocation key is not configured; an Apple sign-in was not revoked")
            return
        }
        try {
            post(apple.revokeUri, mapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret(clientId, key),
                "token" to refreshToken,
                "token_type_hint" to "refresh_token"
            ))
        } catch (ex: RuntimeException) {
            log.warn("Apple token revocation failed: {}", ex.javaClass.simpleName)
        }
    }

    private fun post(uri: String, form: Map<String, String>): Map<*, *>? {
        val body = LinkedMultiValueMap<String, String>().apply { form.forEach { (k, v) -> add(k, v) } }
        return webClientBuilder.build().post().uri(uri)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(BodyInserters.fromFormData(body))
            .retrieve()
            .bodyToMono(Map::class.java)
            .block(TIMEOUT)
    }

    /** The ES256 client secret Apple expects in place of a static secret. */
    private fun clientSecret(clientId: String, key: PrivateKey): String {
        val now = clock.instant()
        return Jwts.builder()
            .header().keyId(apple.keyId).and()
            .issuer(apple.teamId)
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plus(Duration.ofMinutes(5))))
            .audience().add(apple.issuer).and()
            .subject(clientId)
            .signWith(key, Jwts.SIG.ES256)
            .compact()
    }

    companion object {
        private val TIMEOUT: Duration = Duration.ofSeconds(5)
        /** An HTTPS URL without user info, spaces or fragments, as Apple requires for web redirect URIs. */
        private val WEB_REDIRECT = Regex("^https://[A-Za-z0-9.-]+(:\\d{1,5})?(/[^\\s#@]*)?$")

        /** Reads a PKCS#8 EC key from the .p8 text; `\n` escapes are accepted for single-line env values. */
        fun parsePrivateKey(pem: String): PrivateKey {
            val base64 = pem.replace("\\n", "\n")
                .lineSequence()
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("-----") }
                .joinToString("")
            return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)))
        }
    }
}
