package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.mock.http.client.reactive.MockClientHttpRequest
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.ExchangeStrategies
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono

@ExtendWith(OutputCaptureExtension::class)
class NaverProviderMappingTest {

    private fun naverProperties() = FoundationAuthProperties().apply {
        oauth[SocialLoginProvider.NAVER] = FoundationAuthProperties.OAuthProvider(
            clientId = "naver-client-id-123",
            clientSecret = "naver-client-secret-xyz",
            tokenUri = "https://nid.naver.test/oauth2.0/token",
            userInfoUri = "https://openapi.naver.test/v1/nid/me"
        )
    }

    private fun fetch(json: String, status: HttpStatus = HttpStatus.OK): OAuthProviderUserInfo {
        val builder = WebClient.builder().exchangeFunction { request ->
            assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer synthetic-naver-token")
            Mono.just(
                ClientResponse.create(status)
                    .header("Content-Type", "application/json")
                    .body(json)
                    .build()
            )
        }
        return WebClientOAuthProviderClient(builder, naverProperties())
            .fetchUserInfo(SocialLoginProvider.NAVER, "synthetic-naver-token")
    }

    @Test
    fun exchangesAuthorizationCodeUsingFormUrlEncodedPost() {
        var capturedBody = ""
        val builder = WebClient.builder().exchangeFunction { request ->
            assertThat(request.method()).isEqualTo(HttpMethod.POST)
            assertThat(request.url().toString()).isEqualTo("https://nid.naver.test/oauth2.0/token")
            assertThat(request.headers().contentType).isEqualTo(MediaType.APPLICATION_FORM_URLENCODED)
            val mockRequest = MockClientHttpRequest(request.method(), request.url())
            request.writeTo(mockRequest, ExchangeStrategies.withDefaults()).block()
            capturedBody = mockRequest.bodyAsString.block().orEmpty()
            Mono.just(
                ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("""{"access_token":"naver-access-token","token_type":"bearer","expires_in":"3600"}""")
                    .build()
            )
        }

        val token = WebClientOAuthProviderClient(builder, naverProperties())
            .exchangeAuthorizationCode(SocialLoginProvider.NAVER, "auth-code-123", "csrf-state-456")

        assertThat(token).isEqualTo("naver-access-token")
        assertThat(capturedBody).contains("grant_type=authorization_code")
        assertThat(capturedBody).contains("client_id=naver-client-id-123")
        assertThat(capturedBody).contains("client_secret=naver-client-secret-xyz")
        assertThat(capturedBody).contains("code=auth-code-123")
        assertThat(capturedBody).contains("state=csrf-state-456")
    }

    @Test
    fun rejectsBlankCodeOrStateOrProviderTokenError() {
        val errorBuilder = WebClient.builder().exchangeFunction {
            Mono.just(
                ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("""{"error":"invalid_request","error_description":"expired code"}""")
                    .build()
            )
        }
        val client = WebClientOAuthProviderClient(errorBuilder, naverProperties())

        assertThatThrownBy { client.exchangeAuthorizationCode(SocialLoginProvider.NAVER, " ", "state") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { client.exchangeAuthorizationCode(SocialLoginProvider.NAVER, "code", " ") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { client.exchangeAuthorizationCode(SocialLoginProvider.NAVER, "code", "state") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Naver authorization code exchange failed")
    }

    @ParameterizedTest
    @CsvSource("200, no valid data in session, no_valid_session", "401, wrong client secret sandbox-secret, client_secret")
    fun logsOnlyClassifiedTokenFailureDetails(status: Int, description: String, reason: String, output: CapturedOutput) {
        val builder = WebClient.builder().exchangeFunction {
            Mono.just(
                ClientResponse.create(HttpStatus.valueOf(status))
                    .header("Content-Type", "application/json")
                    .body("""{"error":"invalid_request","error_description":"$description","access_token":"synthetic-private-token"}""")
                    .build()
            )
        }
        val client = WebClientOAuthProviderClient(builder, naverProperties())

        assertThatThrownBy {
            client.exchangeAuthorizationCode(SocialLoginProvider.NAVER, "synthetic-private-code", "synthetic-private-state")
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessage("Naver authorization code exchange failed")

        assertThat(output.out)
            .contains("providerStatus=$status, providerError=invalid_request, providerReason=$reason")
            .doesNotContain(description, "sandbox-secret", "synthetic-private-token", "synthetic-private-code",
                "synthetic-private-state", "naver-client-secret-xyz")
    }

    @Test
    fun mapsNaverProfileAndSignupPrefillWithoutPromotingNicknameToRealName() {
        val female = fetch(
            """{"resultcode":"00","message":"success","response":{"id":"naver-user-1","nickname":"보드별명","name":"김네이버","email":"naver@example.com","gender":"F","mobile":"010-1234-5678","mobile_e164":"+821012345678","profile_image":"https://example.com/naver.png"}}"""
        )
        assertThat(female.provider).isEqualTo(SocialLoginProvider.NAVER)
        assertThat(female.providerUserId).isEqualTo("naver-user-1")
        assertThat(female.email).isEqualTo("naver@example.com")
        assertThat(female.profileImageUrl).isEqualTo("https://example.com/naver.png")
        assertThat(female.signupPrefill?.name).isEqualTo("김네이버")
        assertThat(female.signupPrefill?.gender).isEqualTo(ProfileGender.FEMALE)
        assertThat(female.signupPrefill?.phoneNumber).isEqualTo("+821012345678")
        assertThat(female.signupPrefill?.missingConsentScopes).isEmpty()

        val maleFallbackPhone = fetch(
            """{"resultcode":"00","message":"success","response":{"id":"naver-user-2","nickname":"닉네임만","gender":"M","mobile":"010-2222-3333"}}"""
        )
        assertThat(maleFallbackPhone.signupPrefill?.name).isNull()
        assertThat(maleFallbackPhone.signupPrefill?.gender).isEqualTo(ProfileGender.MALE)
        assertThat(maleFallbackPhone.signupPrefill?.phoneNumber).isEqualTo("010-2222-3333")

        val unknownGender = fetch(
            """{"resultcode":"00","message":"success","response":{"id":"naver-user-3","gender":"U"}}"""
        )
        assertThat(unknownGender.signupPrefill?.gender).isNull()
    }

    @Test
    fun rejectsNonSuccessNaverUserInfoResponses() {
        assertThatThrownBy {
            fetch("""{"resultcode":"024","message":"Authentication failed"}""")
        }.isInstanceOf(IllegalStateException::class.java)
    }
}
