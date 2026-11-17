package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.*
import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono

class KakaoProviderMappingTest {
    private fun fetch(json: String): SignupPrefill {
        val properties = FoundationAuthProperties().apply { oauth[SocialLoginProvider.KAKAO] = FoundationAuthProperties.OAuthProvider(userInfoUri = "https://example.test/me") }
        val builder = WebClient.builder().exchangeFunction { request ->
            assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer synthetic-provider-token")
            Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type","application/json").body(json).build())
        }
        return WebClientOAuthProviderClient(builder,properties).fetchUserInfo(SocialLoginProvider.KAKAO,"synthetic-provider-token").signupPrefill!!
    }
    @Test fun mapsGenderAndRealAccountNameWithoutPromotingNicknameToRealName() {
        val actual = fetch("""{"id":42,"kakao_account":{"name":"실명","gender":"female","phone_number":"+82 10-0000-0000","profile":{"nickname":"별명"}}}""")
        assertThat(actual.name).isEqualTo("실명")
        assertThat(actual.gender).isEqualTo(ProfileGender.FEMALE)
        assertThat(actual.missingConsentScopes).isEmpty()
        assertThat(fetch("""{"id":42,"kakao_account":{"gender":"male","profile":{"nickname":"별명"}}}""").gender).isEqualTo(ProfileGender.MALE)
        assertThat(fetch("""{"id":42,"kakao_account":{"gender":"unknown","profile":{"nickname":"별명"}}}""").gender).isNull()
        assertThat(fetch("""{"id":42,"kakao_account":{"profile":{"nickname":"별명"}}}""").name).isNull()
    }
    @Test fun reportsOnlyProviderFieldsThatNeedAdditionalConsent() {
        val hint = fetch("""{"id":42,"kakao_account":{"name_needs_agreement":true,"gender_needs_agreement":true,"phone_number_needs_agreement":true}}""")
        assertThat(hint.missingConsentScopes).containsExactly("name","phone_number","gender")
        assertThat(hint.name).isNull(); assertThat(hint.phoneNumber).isNull(); assertThat(hint.gender).isNull()
    }
}
