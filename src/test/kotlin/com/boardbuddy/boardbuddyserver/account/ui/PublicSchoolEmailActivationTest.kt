package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountService
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerificationService
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationJwtAuthenticationFilter
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime

class PublicSchoolEmailActivationTest {
    private lateinit var mvc: MockMvc
    private lateinit var verification: SchoolEmailVerificationService
    private lateinit var accounts: AccountRepository
    private lateinit var expiredToken: String

    @BeforeEach
    fun setUp() {
        val properties = FoundationAuthProperties().apply {
            jwt.secret = "synthetic-public-activation-test-secret-at-least-32-characters"
            jwt.accessTokenExpiration = -60_000
        }
        val jwt = FoundationJwtService(properties)
        expiredToken = jwt.generateAccessToken(2L)
        verification = mock()
        accounts = mock()
        val controller = AccountController(mock<AccountService>(), mock<com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService>(), jwt, mock<PhoneVerificationService>(), verification)
        mvc = MockMvcBuilders.standaloneSetup(controller)
            .addFilters<StandaloneMockMvcBuilder>(FoundationJwtAuthenticationFilter(jwt, accounts, ObjectMapper()))
            .build()
    }

    @ParameterizedTest
    @ValueSource(strings = ["expired", "malformed", "absent"])
    fun linkProofCanActivateItsStudentWithoutDependingOnTheBrowserSession(session: String) {
        whenever(verification.activate("synthetic-proof")).thenReturn(
            SchoolEmailVerificationService.VerificationResult(
                7L, "Test University", "st***@university.ac.kr",
                UniversityVerificationStatus.VERIFIED, LocalDateTime.now()
            )
        )
        val request = post("/api/accounts/school-email-verifications/activate")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"token":"synthetic-proof"}""")
        if (session != "absent") {
            request.header("Authorization", "Bearer " + if (session == "expired") expiredToken else "malformed")
        }
        mvc.perform(request)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accountId").value(7))
            .andExpect(jsonPath("$.data.status").value("VERIFIED"))
        verifyNoInteractions(accounts)
    }

    @Test
    fun bypassingSessionAuthenticationDoesNotBypassRequiredLinkProof() {
        mvc.perform(post("/api/accounts/school-email-verifications/activate")
            .header("Authorization", "Bearer $expiredToken")
            .contentType(MediaType.APPLICATION_JSON).content("""{"token":""}"""))
            .andExpect(status().isBadRequest)
        verifyNoInteractions(verification, accounts)
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "/api/accounts/school-email-verifications",
        "/api/accounts/school-email-verifications/challenge/confirm",
        "/api/accounts/school-email-verifications/activate/extra"
    ])
    fun neighboringProtectedRoutesStillRejectAnExpiredSession(path: String) {
        mvc.perform(post(path).header("Authorization", "Bearer $expiredToken")
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(verification, accounts)
    }
}
