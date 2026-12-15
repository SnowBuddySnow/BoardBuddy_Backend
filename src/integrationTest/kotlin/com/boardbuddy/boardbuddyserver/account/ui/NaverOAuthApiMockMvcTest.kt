package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPrefill
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:naver_oauth_api_mockmvc_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "boardbuddy.auth.phone-verification.required=true",
        "boardbuddy.auth.phone-verification.min-request-interval-seconds=0",
        "boardbuddy.auth.oauth.naver.client-id=naver-public-client-id",
        "boardbuddy.auth.oauth.naver.client-secret=super-secret-naver-value",
        "boardbuddy.auth.oauth.kakao.client-id=local-kakao-client-id"
    ]
)
class NaverOAuthApiMockMvcTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var schoolRepository: SchoolRepository
    @MockitoBean private lateinit var oauthProviderClient: OAuthProviderClient
    @MockitoBean private lateinit var phoneVerificationSender: PhoneVerificationSender

    @Test
    fun returnsPublicProviderConfigWithoutExposingSecretOrPlaceholders() {
        mockMvc.perform(get("/api/auth/social/naver/config"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.provider").value("NAVER"))
            .andExpect(jsonPath("$.data.enabled").value(true))
            .andExpect(jsonPath("$.data.clientId").value("naver-public-client-id"))
            .andExpect(content().string(not(containsString("super-secret-naver-value"))))

        mockMvc.perform(get("/api/auth/social/kakao/config"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.provider").value("KAKAO"))
            .andExpect(jsonPath("$.data.enabled").value(false))
            .andExpect(jsonPath("$.data.clientId").doesNotExist())

        mockMvc.perform(get("/api/auth/social/apple/config"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.provider").value("APPLE"))
            .andExpect(jsonPath("$.data.enabled").value(false))
            .andExpect(jsonPath("$.data.clientId").doesNotExist())
    }

    @Test
    fun appleIdentityTokenLoginPersistsAnAppleSocialIdentity() {
        whenever(oauthProviderClient.fetchUserInfo(SocialLoginProvider.APPLE, "synthetic-apple-identity-token"))
            .thenReturn(
                OAuthProviderUserInfo(
                    provider = SocialLoginProvider.APPLE,
                    providerUserId = "001234.apple-subject.0987",
                    email = "relay@privaterelay.appleid.com",
                    profileImageUrl = null
                )
            )

        mockMvc.perform(
            post("/api/auth/social/apple").header("Authorization", "Bearer synthetic-apple-identity-token")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.provider").value("APPLE"))
            .andExpect(jsonPath("$.data.accountId").isNumber)
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)
    }

    @Test
    fun exchangesNaverAuthorizationCodeAndReturnsLoginTokensAndPrefill() {
        whenever(
            oauthProviderClient.exchangeAuthorizationCode(
                SocialLoginProvider.NAVER,
                "valid-naver-code",
                "valid-csrf-state",
                null
            )
        ).thenReturn("naver-access-token")
        whenever(
            oauthProviderClient.fetchUserInfo(SocialLoginProvider.NAVER, "naver-access-token")
        ).thenReturn(
            OAuthProviderUserInfo(
                provider = SocialLoginProvider.NAVER,
                providerUserId = "naver-uid-1001",
                email = "naver-user@example.com",
                profileImageUrl = "https://example.com/avatar.png",
                signupPrefill = SignupPrefill(
                    name = "김네이버",
                    phoneNumber = "+821099998888",
                    gender = ProfileGender.FEMALE
                )
            )
        )

        mockMvc.perform(
            post("/api/auth/social/naver/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"valid-naver-code","state":"valid-csrf-state"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.provider").value("NAVER"))
            .andExpect(jsonPath("$.data.status").value("PENDING_PROFILE"))
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)
            .andExpect(jsonPath("$.data.refreshToken").isNotEmpty)
            .andExpect(jsonPath("$.data.signupPrefill.name").value("김네이버"))
            .andExpect(jsonPath("$.data.signupPrefill.phoneNumber").value("+821099998888"))
            .andExpect(jsonPath("$.data.signupPrefill.gender").value("FEMALE"))
    }

    @Test
    fun rejectsMissingCodeOrUnsupportedProvider() {
        mockMvc.perform(
            post("/api/auth/social/naver/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"  ","state":"valid-csrf-state"}""")
        )
            .andExpect(status().isBadRequest)

        mockMvc.perform(
            post("/api/auth/social/unknown/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"valid-code","state":"valid-state"}""")
        )
            .andExpect(status().isBadRequest)
    }

    @Test
    fun phoneVerificationMergesNaverLoginIntoExistingKakaoAccountAndPreservesOnePhoneOneAccount() {
        var lastOtp = ""
        doAnswer { invocation ->
            lastOtp = invocation.getArgument(1)
            null
        }.whenever(phoneVerificationSender).sendVerificationCode(any(), any())

        whenever(oauthProviderClient.fetchUserInfo(SocialLoginProvider.KAKAO, "kakao-token-merge"))
            .thenReturn(
                OAuthProviderUserInfo(
                    provider = SocialLoginProvider.KAKAO,
                    providerUserId = "kakao-merge-uid",
                    email = "merge-user@example.com",
                    profileImageUrl = null
                )
            )
        whenever(
            oauthProviderClient.exchangeAuthorizationCode(
                SocialLoginProvider.NAVER,
                "naver-merge-code",
                "naver-merge-state",
                null
            )
        ).thenReturn("naver-token-merge")
        whenever(oauthProviderClient.fetchUserInfo(SocialLoginProvider.NAVER, "naver-token-merge"))
            .thenReturn(
                OAuthProviderUserInfo(
                    provider = SocialLoginProvider.NAVER,
                    providerUserId = "naver-merge-uid",
                    email = "merge-user@naver.com",
                    profileImageUrl = null
                )
            )

        // 1. User signs up with Kakao and verifies phone 010-7777-8888
        val kakaoLoginJson = mockMvc.perform(
            post("/api/auth/social/kakao")
                .header("Authorization", "Bearer kakao-token-merge")
        )
            .andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val kakaoData = objectMapper.readTree(kakaoLoginJson).path("data")
        val existingAccountId = kakaoData.path("accountId").asLong()
        val kakaoTempToken = kakaoData.path("accessToken").asString()

        val kakaoChallengeJson = mockMvc.perform(
            post("/api/accounts/phone-verifications")
                .header("Authorization", "Bearer $kakaoTempToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"phoneNumber":"010-7777-8888"}""")
        )
            .andExpect(status().isAccepted)
            .andReturn().response.contentAsString
        val kakaoChallengeId = objectMapper.readTree(kakaoChallengeJson).path("data").path("challengeId").asString()

        mockMvc.perform(
            post("/api/accounts/phone-verifications/$kakaoChallengeId/confirm")
                .header("Authorization", "Bearer $kakaoTempToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"$lastOtp"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.resolution").value("VERIFIED"))
            .andExpect(jsonPath("$.data.linkedProviders[0]").value("KAKAO"))

        val school = schoolRepository.saveAndFlush(School(name = "통합테스트대학교"))
        mockMvc.perform(
            put("/api/accounts/$existingAccountId/profile")
                .header("Authorization", "Bearer $kakaoTempToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"userType":"KUSBF","displayName":"통합회원","schoolId":${school.id},"studentNumber":"20260001","gender":"FEMALE","phoneNumber":"010-7777-8888"}"""
                )
        )
            .andExpect(status().isOk)

        // 2. Same user logs in with Naver for the first time -> pending account created with refresh session
        val naverPendingJson = mockMvc.perform(
            post("/api/auth/social/naver/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"naver-merge-code","state":"naver-merge-state"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("PENDING_PROFILE"))
            .andReturn().response.contentAsString
        val naverPendingData = objectMapper.readTree(naverPendingJson).path("data")
        val pendingAccountId = naverPendingData.path("accountId").asLong()
        val naverTempToken = naverPendingData.path("accessToken").asString()
        assertThat(pendingAccountId).isNotEqualTo(existingAccountId)

        // 3. Phone verification with same phone merges Naver into existing Kakao account
        val naverChallengeJson = mockMvc.perform(
            post("/api/accounts/phone-verifications")
                .header("Authorization", "Bearer $naverTempToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"phoneNumber":"010-7777-8888"}""")
        )
            .andExpect(status().isAccepted)
            .andReturn().response.contentAsString
        val naverChallengeId = objectMapper.readTree(naverChallengeJson).path("data").path("challengeId").asString()

        val mergeConfirmJson = mockMvc.perform(
            post("/api/accounts/phone-verifications/$naverChallengeId/confirm")
                .header("Authorization", "Bearer $naverTempToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"$lastOtp"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.resolution").value("LINKED_EXISTING_ACCOUNT"))
            .andExpect(jsonPath("$.data.accountId").value(existingAccountId))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.linkedProviders[0]").value("KAKAO"))
            .andExpect(jsonPath("$.data.linkedProviders[1]").value("NAVER"))
            .andReturn().response.contentAsString
        val mergedAccessToken = objectMapper.readTree(mergeConfirmJson).path("data").path("accessToken").asString()

        // 4. Both Naver and Kakao now log into the exact same ACTIVE account, and /users/me shows both providers
        mockMvc.perform(
            post("/api/auth/social/naver/code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"code":"naver-merge-code","state":"naver-merge-state"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.accountId").value(existingAccountId))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))

        mockMvc.perform(
            post("/api/auth/social/kakao")
                .header("Authorization", "Bearer kakao-token-merge")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.accountId").value(existingAccountId))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))

        mockMvc.perform(
            get("/api/users/me")
                .header("Authorization", "Bearer $mergedAccessToken")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.userId").value(existingAccountId))
            .andExpect(jsonPath("$.data.socialProviders[0]").value("KAKAO"))
            .andExpect(jsonPath("$.data.socialProviders[1]").value("NAVER"))
    }
}
