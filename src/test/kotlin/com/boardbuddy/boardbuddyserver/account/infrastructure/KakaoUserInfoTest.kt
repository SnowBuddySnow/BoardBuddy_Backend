package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper

class KakaoUserInfoTest {
    @Test
    fun separatesAccountNameAndPhoneFromProfileNickname() {
        val info = ObjectMapper().readValue(
            """{"id":42,"kakao_account":{"name":"가상 실명","phone_number":"+82 10-0000-0000","profile":{"nickname":"눈사람"}}}""",
            KakaoUserInfo::class.java
        )
        assertThat(info.kakaoAccount?.name).isEqualTo("가상 실명")
        assertThat(info.kakaoAccount?.phoneNumber).isEqualTo("+82 10-0000-0000")
        assertThat(info.getNickname()).isEqualTo("눈사람")
    }

    @Test
    fun unavailableScopesDoNotTurnNicknameIntoRealName() {
        val info = ObjectMapper().readValue(
            """{"id":42,"kakao_account":{"profile":{"nickname":"눈사람"}}}""", KakaoUserInfo::class.java
        )
        assertThat(info.kakaoAccount?.name).isNull()
        assertThat(info.kakaoAccount?.phoneNumber).isNull()
    }
}
