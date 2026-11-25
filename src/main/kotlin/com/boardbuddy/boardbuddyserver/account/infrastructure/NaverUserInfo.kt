package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * 네이버 사용자 정보 응답
 */
class NaverUserInfo(
    @JsonProperty("resultcode")
    var resultCode: String? = null,

    @JsonProperty("message")
    var message: String? = null,

    @JsonProperty("response")
    var response: NaverResponse? = null
) {
    class NaverResponse(
        @JsonProperty("id")
        var id: String? = null,

        @JsonProperty("nickname")
        var nickname: String? = null,

        @JsonProperty("name")
        var name: String? = null,

        @JsonProperty("email")
        var email: String? = null,

        @JsonProperty("gender")
        var gender: String? = null,

        @JsonProperty("mobile")
        var mobile: String? = null,

        @JsonProperty("mobile_e164")
        var mobileE164: String? = null,

        @JsonProperty("profile_image")
        var profileImage: String? = null
    )

    fun getSocialId(): String? {
        return response?.id
    }

    fun getNickname(): String? {
        return response?.nickname
    }

    fun getEmail(): String? {
        return response?.email
    }

    fun getProfileImageUrl(): String? {
        return response?.profileImage
    }
}
