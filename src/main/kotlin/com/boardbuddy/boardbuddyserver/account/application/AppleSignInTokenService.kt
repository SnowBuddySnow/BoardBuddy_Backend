package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInUnavailableException
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import io.jsonwebtoken.Jwts
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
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
 * Once the revocation key is configured (production requires it whenever Apple is enabled), the
 * exchange is part of signing in: without a code, or if Apple does not confirm it, nobody is signed in,
 * so every Apple account can be revoked later. A failed revocation must not block deletion: the token
 * waits in a durable queue and is retried, and logs never carry token values.
 */
@Service
class AppleSignInTokenService(
    authProperties: FoundationAuthProperties,
    private val store: AppleSignInStore,
    private val webClientBuilder: WebClient.Builder,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager
) {
    private val ownTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }
    private val log = LoggerFactory.getLogger(javaClass)
    private val apple = authProperties.apple

    // Parsed at startup so a malformed key stops the deploy instead of failing every Apple sign-in.
    private val signingKey: PrivateKey? = when {
        apple.canRevoke -> try {
            parsePrivateKey(apple.privateKey!!)
        } catch (ex: Exception) {
            throw IllegalStateException("APPLE_PRIVATE_KEY is not a valid PKCS#8 EC private key", ex)
        }
        else -> {
            if (listOf(apple.teamId, apple.keyId, apple.privateKey).any { !it.isNullOrBlank() }) {
                log.warn("Apple revocation is partly configured; set APPLE_TEAM_ID, APPLE_KEY_ID and APPLE_PRIVATE_KEY together")
            }
            null
        }
    }

    /** An exchanged authorization: the refresh token to keep and Apple's own ID token for the code. */
    class Exchange(val refreshToken: String, val idToken: String) {
        override fun toString() = "Exchange(<redacted>)"
    }

    /**
     * Exchanges [authorizationCode] with Apple. Returns null only while revocation is not configured
     * (development); then sign-in proceeds without a stored token, as before.
     *
     * Codes from the web (Sign in with Apple JS) are bound to the redirect URI the page authorized with,
     * so Apple needs it back; native codes have none. A rejected code or a malformed redirect is the
     * caller's error (400); Apple being unreachable is [AppleSignInUnavailableException] (503).
     */
    fun exchange(clientId: String, authorizationCode: String?, redirectUri: String? = null): Exchange? {
        val redirect = redirectUri?.trim()?.also {
            require(it.length <= 512 && WEB_REDIRECT.matches(it)) { INVALID_REDIRECT }
        }
        val key = signingKey ?: run {
            log.warn("Apple revocation key is not configured; account deletion cannot revoke this Apple sign-in")
            return null
        }
        val code = authorizationCode?.trim()?.takeIf { it.isNotEmpty() && it.length <= 1024 }
            ?: throw IllegalArgumentException(NOT_CONFIRMED)
        val form = mutableMapOf(
            "client_id" to clientId,
            "client_secret" to clientSecret(clientId, key),
            "code" to code,
            "grant_type" to "authorization_code"
        )
        if (redirect != null) form["redirect_uri"] = redirect
        val response = try {
            post(apple.tokenUri, form)
        } catch (ex: WebClientResponseException) {
            log.warn("Apple token exchange was refused: {}", ex.statusCode.value())
            if (ex.statusCode.is4xxClientError) throw IllegalArgumentException(NOT_CONFIRMED)
            throw AppleSignInUnavailableException(UNAVAILABLE)
        } catch (ex: RuntimeException) {
            log.warn("Apple token exchange failed: {}", ex.javaClass.simpleName)
            throw AppleSignInUnavailableException(UNAVAILABLE)
        }
        val refreshToken = (response?.get("refresh_token") as? String)?.takeIf { it.isNotBlank() && it.length <= 512 }
        val idToken = (response?.get("id_token") as? String)?.takeIf { it.isNotBlank() }
        if (refreshToken == null || idToken == null) {
            log.warn("Apple token exchange returned no refresh token or ID token")
            throw IllegalArgumentException(NOT_CONFIRMED)
        }
        return Exchange(refreshToken, idToken)
    }

    /** Keeps an exchanged refresh token for the account so its deletion can revoke it. */
    fun save(accountId: Long, clientId: String, refreshToken: String) {
        store.saveToken(accountId, clientId, refreshToken, LocalDateTime.now(clock))
    }

    /**
     * Moves the account's Apple tokens into the revocation queue in the current transaction and tries
     * them with Apple once it commits, so a rolled-back deletion leaves the Apple authorization intact
     * and a failed call is retried by [revokeDue] instead of being lost.
     */
    fun revokeOnErasure(accountId: Long) {
        val queued = store.queueRevocations(accountId, LocalDateTime.now(clock))
        if (queued.isEmpty()) return
        val attempt = { queued.forEach { attempt(it, 0) } }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                // Never throws: the deletion has committed and must be reported as done.
                override fun afterCommit() = try {
                    attempt()
                } catch (ex: RuntimeException) {
                    log.warn("Apple revocation will be retried: {}", ex.javaClass.simpleName)
                }
            })
        } else {
            attempt()
        }
    }

    /** Retries queued revocations that are due. Called by [AppleRevocationScheduler]. */
    fun revokeDue() {
        if (signingKey == null) return
        store.dueRevocations(LocalDateTime.now(clock), MAX_REVOCATION_ATTEMPTS, REVOCATION_BATCH)
            .forEach { (id, attempts) ->
                try {
                    attempt(id, attempts)
                } catch (ex: RuntimeException) {
                    log.warn("Apple revocation {} will be retried: {}", id, ex.javaClass.simpleName)
                }
            }
    }

    /**
     * One attempt at a queued revocation. Claiming and deleting each run in their own short
     * transaction (also when called from afterCommit, where the finished transaction's connection
     * would not commit), and Apple is called outside both.
     */
    private fun attempt(id: Long, attempts: Int) {
        val key = signingKey ?: run {
            log.warn("Apple revocation key is not configured; a queued Apple revocation is waiting")
            return
        }
        val now = LocalDateTime.now(clock)
        // The backoff is set as the row is claimed, so a crash or a failed call leaves it due later.
        val claimed = ownTransaction.execute { store.claimRevocation(id, attempts, now, now.plus(retryDelay(attempts))) } ?: return
        val revoked = try {
            post(apple.revokeUri, mapOf(
                "client_id" to claimed.clientId,
                "client_secret" to clientSecret(claimed.clientId, key),
                "token" to claimed.refreshToken,
                "token_type_hint" to "refresh_token"
            ))
            true
        } catch (ex: RuntimeException) {
            val status = (ex as? WebClientResponseException)?.statusCode?.value()
            if (claimed.attempts >= MAX_REVOCATION_ATTEMPTS) {
                log.error("Apple revocation {} gave up after {} attempts ({}); review it in apple_sign_in_revocations", id, claimed.attempts, status ?: ex.javaClass.simpleName)
            } else {
                log.warn("Apple revocation {} failed ({}); attempt {} of {}", id, status ?: ex.javaClass.simpleName, claimed.attempts, MAX_REVOCATION_ATTEMPTS)
            }
            false
        }
        if (revoked) ownTransaction.executeWithoutResult { store.deleteRevocation(id) }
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
        /** About three weeks of retries with the capped backoff below, then an operator reviews the row. */
        const val MAX_REVOCATION_ATTEMPTS = 25
        private const val REVOCATION_BATCH = 20

        /** 15 minutes doubling per failed attempt, capped at a day. */
        fun retryDelay(failedAttempts: Int): Duration =
            Duration.ofMinutes(15).multipliedBy(1L shl failedAttempts.coerceIn(0, 7)).coerceAtMost(Duration.ofDays(1))
        const val NOT_CONFIRMED = "Apple 로그인을 확인하지 못했어요. 다시 시도해 주세요."
        private const val INVALID_REDIRECT = "Apple 로그인 주소가 올바르지 않아요."
        private const val UNAVAILABLE = "Apple 로그인을 지금 사용할 수 없어요. 잠시 후 다시 시도해 주세요."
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
