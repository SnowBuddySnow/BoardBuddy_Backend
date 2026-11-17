package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * 카카오 사용자 정보 응답
 */
class KakaoUserInfo(
    @JsonProperty("id")
    var id: Long? = null,

    @JsonProperty("kakao_account")
    var kakaoAccount: KakaoAccount? = null
) {
    class KakaoAccount(
        @JsonProperty("profile")
        var profile: Profile? = null,

        @JsonProperty("email")
        var email: String? = null,
        @JsonProperty("name") var name: String? = null,
        @JsonProperty("phone_number") var phoneNumber: String? = null,
        @JsonProperty("gender") var gender: String? = null,
        @JsonProperty("name_needs_agreement") var nameNeedsAgreement: Boolean? = null,
        @JsonProperty("phone_number_needs_agreement") var phoneNeedsAgreement: Boolean? = null,
        @JsonProperty("gender_needs_agreement") var genderNeedsAgreement: Boolean? = null
    ) {
        class Profile(
            @JsonProperty("nickname")
            var nickname: String? = null,

            @JsonProperty("profile_image_url")
            var profileImageUrl: String? = null
        )
    }

    fun getSocialId(): String {
        return id.toString()
    }

    fun getNickname(): String? {
        return kakaoAccount?.profile?.nickname
    }

    fun getEmail(): String? {
        return kakaoAccount?.email
    }

    fun getProfileImageUrl(): String? {
        return kakaoAccount?.profile?.profileImageUrl
    }
}
