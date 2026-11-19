package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient

@Component
class WebClientOAuthProviderClient(
    private val webClientBuilder: WebClient.Builder,
    private val authProperties: FoundationAuthProperties
) : OAuthProviderClient {

    override fun fetchUserInfo(provider: SocialLoginProvider, accessToken: String): OAuthProviderUserInfo {
        return when (provider) {
            SocialLoginProvider.KAKAO -> fetchKakaoUserInfo(accessToken)
            SocialLoginProvider.NAVER -> fetchNaverUserInfo(accessToken)
        }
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
                    "female" -> com.boardbuddy.boardbuddyserver.account.domain.ProfileGender.FEMALE
                    "male" -> com.boardbuddy.boardbuddyserver.account.domain.ProfileGender.MALE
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
        val userInfo = webClientBuilder.build()
            .get()
            .uri(authProperties.requireProvider(SocialLoginProvider.NAVER).userInfoUri!!)
            .header("Authorization", "Bearer $accessToken")
            .retrieve()
            .bodyToMono(NaverUserInfo::class.java)
            .block()

        if (userInfo == null || "00" != userInfo.resultCode || userInfo.getSocialId() == null) {
            throw IllegalStateException("Naver user info response was invalid")
        }
        return OAuthProviderUserInfo(
            SocialLoginProvider.NAVER,
            userInfo.getSocialId()!!,
            userInfo.getEmail(),
            userInfo.getProfileImageUrl()
        )
    }
}
