package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPrefill
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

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
        "boardbuddy.auth.oauth.naver.client-id=naver-public-client-id",
        "boardbuddy.auth.oauth.naver.client-secret=super-secret-naver-value",
        "boardbuddy.auth.oauth.kakao.client-id=local-kakao-client-id"
    ]
)
class NaverOAuthApiMockMvcTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @MockitoBean private lateinit var oauthProviderClient: OAuthProviderClient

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
}
