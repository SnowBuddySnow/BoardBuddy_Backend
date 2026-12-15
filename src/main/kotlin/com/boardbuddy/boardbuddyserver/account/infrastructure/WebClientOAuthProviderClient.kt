package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.fasterxml.jackson.annotation.JsonProperty
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import java.util.Locale

@Component
class WebClientOAuthProviderClient(
    private val webClientBuilder: WebClient.Builder,
    private val authProperties: FoundationAuthProperties
) : OAuthProviderClient {
    private val log = LoggerFactory.getLogger(javaClass)
    private val appleVerifier = AppleIdentityTokenVerifier(webClientBuilder, authProperties.apple)

    override fun exchangeAuthorizationCode(
        provider: SocialLoginProvider,
        code: String,
        state: String?,
        redirectUri: String?
    ): String {
        return when (provider) {
            SocialLoginProvider.NAVER -> exchangeNaverAuthorizationCode(code, state)
            SocialLoginProvider.KAKAO, SocialLoginProvider.APPLE -> throw IllegalArgumentException(
                "Authorization code exchange is not supported for provider: $provider"
            )
        }
    }

    override fun fetchUserInfo(provider: SocialLoginProvider, accessToken: String): OAuthProviderUserInfo {
        return when (provider) {
            SocialLoginProvider.KAKAO -> fetchKakaoUserInfo(accessToken)
            SocialLoginProvider.NAVER -> fetchNaverUserInfo(accessToken)
            // The native app sends Apple's identity token in place of an access token.
            SocialLoginProvider.APPLE -> appleVerifier.verify(accessToken)
        }
    }

    private fun exchangeNaverAuthorizationCode(code: String, state: String?): String {
        val normalizedCode = code.trim()
        val normalizedState = state?.trim().orEmpty()
        if (normalizedCode.isEmpty()) {
            throw IllegalArgumentException("Naver authorization code is required")
        }
        if (normalizedState.isEmpty()) {
            throw IllegalArgumentException("Naver OAuth state is required")
        }

        val config = authProperties.requireProvider(SocialLoginProvider.NAVER)
        val tokenUri = config.tokenUri?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Naver OAuth token URI is not configured")
        val clientId = config.clientId?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Naver OAuth client ID is not configured")
        val clientSecret = config.clientSecret?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Naver OAuth client secret is not configured")

        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "authorization_code")
            add("client_id", clientId)
            add("client_secret", clientSecret)
            add("code", normalizedCode)
            add("state", normalizedState)
        }

        val response = try {
            webClientBuilder.build()
                .post()
                .uri(tokenUri)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .toEntity(NaverTokenResponse::class.java)
                .block()
        } catch (ex: WebClientResponseException) {
            val error = try {
                ex.getResponseBodyAs(NaverTokenResponse::class.java)
            } catch (_: RuntimeException) {
                null
            }
            logNaverTokenFailure(ex.statusCode.value(), error)
            throw IllegalStateException("Naver authorization code exchange failed")
        }

        val tokenResponse = response?.body
        val accessToken = tokenResponse?.accessToken?.takeIf { it.isNotBlank() }
        if (tokenResponse == null || !tokenResponse.error.isNullOrBlank() || accessToken == null) {
            logNaverTokenFailure(response?.statusCode?.value(), tokenResponse)
            throw IllegalStateException("Naver authorization code exchange failed")
        }
        return accessToken
    }

    private fun logNaverTokenFailure(status: Int?, response: NaverTokenResponse?) {
        val error = when (response?.error) {
            "invalid_request", "invalid_client", "invalid_grant", "unauthorized_client",
            "unsupported_response_type", "access_denied", "server_error", "temporarily_unavailable" -> response.error
            null, "" -> if (response == null) "missing_response" else "missing_access_token"
            else -> "unrecognized_error"
        }
        val reason = when {
            response?.errorDescription.equals("no valid data in session", ignoreCase = true) -> "no_valid_session"
            response?.errorDescription?.contains("client secret", ignoreCase = true) == true -> "client_secret"
            else -> "unspecified"
        }
        log.warn("Naver OAuth token exchange failed (providerStatus={}, providerError={}, providerReason={})",
            status, error, reason)
    }

    private fun fetchKakaoUserInfo(accessToken: String): OAuthProviderUserInfo {
        val userInfo = webClientBuilder.build()
            .get()
            .uri(authProperties.requireProvider(SocialLoginProvider.KAKAO).userInfoUri!!)
            .header("Authorization", "Bearer $accessToken")
            .retrieve()
            .bodyToMono(KakaoUserInfo::class.java)
            .block()

        if (userInfo == null || userInfo.id == null) {
            throw IllegalStateException("Kakao user info response was invalid")
        }
        return OAuthProviderUserInfo(
            SocialLoginProvider.KAKAO,
            userInfo.getSocialId(),
            userInfo.getEmail(),
            userInfo.getProfileImageUrl(),
            SignupPrefill(userInfo.kakaoAccount?.name?.takeIf { it.isNotBlank() }?.take(50),
                userInfo.kakaoAccount?.phoneNumber?.take(100),
                when (userInfo.kakaoAccount?.gender?.lowercase()) {
                    "female" -> ProfileGender.FEMALE
                    "male" -> ProfileGender.MALE
                    else -> null
                },
                buildList {
                    if (userInfo.kakaoAccount?.nameNeedsAgreement == true) add("name")
                    if (userInfo.kakaoAccount?.phoneNeedsAgreement == true) add("phone_number")
                    if (userInfo.kakaoAccount?.genderNeedsAgreement == true) add("gender")
                })
        )
    }

    private fun fetchNaverUserInfo(accessToken: String): OAuthProviderUserInfo {
        val userInfo = try {
            webClientBuilder.build()
                .get()
                .uri(authProperties.requireProvider(SocialLoginProvider.NAVER).userInfoUri!!)
                .header("Authorization", "Bearer $accessToken")
                .retrieve()
                .bodyToMono(NaverUserInfo::class.java)
                .block()
        } catch (ex: WebClientResponseException) {
            throw IllegalStateException("Naver user info response was invalid")
        }

        if (userInfo == null || "00" != userInfo.resultCode || userInfo.getSocialId().isNullOrBlank()) {
            throw IllegalStateException("Naver user info response was invalid")
        }
        val response = userInfo.response
        val phoneNumber = (
            response?.mobileE164?.takeIf { it.isNotBlank() }
                ?: response?.mobile?.takeIf { it.isNotBlank() }
            )?.take(100)
        val prefill = SignupPrefill(
            name = response?.name?.takeIf { it.isNotBlank() }?.take(50),
            phoneNumber = phoneNumber,
            gender = when (response?.gender?.uppercase(Locale.ROOT)) {
                "F" -> ProfileGender.FEMALE
                "M" -> ProfileGender.MALE
                else -> null
            }
        )
        return OAuthProviderUserInfo(
            SocialLoginProvider.NAVER,
            userInfo.getSocialId()!!,
            userInfo.getEmail(),
            userInfo.getProfileImageUrl(),
            prefill
        )
    }

    private class NaverTokenResponse(
        @JsonProperty("access_token")
        var accessToken: String? = null,
        @JsonProperty("refresh_token")
        var refreshToken: String? = null,
        @JsonProperty("token_type")
        var tokenType: String? = null,
        @JsonProperty("expires_in")
        var expiresIn: String? = null,
        @JsonProperty("error")
        var error: String? = null,
        @JsonProperty("error_description")
        var errorDescription: String? = null
    )
}
