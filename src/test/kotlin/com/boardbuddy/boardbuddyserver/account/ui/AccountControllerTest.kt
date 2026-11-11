package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountService
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerificationService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import java.time.LocalDateTime
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class AccountControllerTest {

    @Mock lateinit var accountService: AccountService
    @Mock lateinit var refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
    @Mock lateinit var jwtService: FoundationJwtService
    @Mock lateinit var phoneVerificationService: PhoneVerificationService
    @Mock lateinit var schoolEmailVerificationService: SchoolEmailVerificationService
    @InjectMocks lateinit var controller: AccountController

    @Test
    fun profileCompletionSucceedsWhenOptionalSchoolEmailDeliveryIsUnavailable() {
        val accountId = 17L
        val account = Account(
            id = accountId,
            status = AccountStatus.ACTIVE,
            userType = AccountType.KUSBF,
            universityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED
        )
        val profile = AccountProfile(
            accountId = accountId,
            account = account,
            displayName = "Student",
            email = "student@university.ac.kr",
            studentNumber = "20260001",
            gender = ProfileGender.FEMALE
        )
        whenever(accountService.completeProfile(eq(accountId), any())).thenReturn(profile)
        whenever(schoolEmailVerificationService.startIfConfigured(accountId))
            .thenThrow(SchoolEmailVerificationUnavailableException("SMTP unavailable"))
        whenever(jwtService.generateAccessToken(accountId)).thenReturn("access-token")
        whenever(refreshTokenService.issue(accountId)).thenReturn("refresh-token")

        val response = controller.completeProfile(
            accountId,
            accountId,
            AccountController.AccountProfileRequest(
                AccountType.KUSBF,
                "Student",
                "student@university.ac.kr",
                1L,
                "20260001",
                ProfileGender.FEMALE,
                "010-1234-5678"
            )
        )

        assertThat(response.statusCode.value()).isEqualTo(200)
        assertThat(response.body).isNotNull
        assertThat(response.body!!.data?.schoolEmailVerification).isNull()
        assertThat(response.body!!.data?.universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
    }

    @Test
    fun profileCompletionReportsPendingWhenOptionalSchoolEmailWasStarted() {
        val accountId = 18L
        val account = Account(
            id = accountId,
            status = AccountStatus.ACTIVE,
            userType = AccountType.KUSBF,
            universityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED
        )
        val profile = AccountProfile(
            accountId = accountId,
            account = account,
            displayName = "Student",
            email = "student@university.ac.kr",
            studentNumber = "20260002",
            gender = ProfileGender.FEMALE
        )
        val challenge = SchoolEmailVerificationService.ChallengeStarted(
            "challenge-id",
            "st***@university.ac.kr",
            900,
            60,
            LocalDateTime.now().plusMinutes(15)
        )
        whenever(accountService.completeProfile(eq(accountId), any())).thenReturn(profile)
        whenever(schoolEmailVerificationService.startIfConfigured(accountId))
            .thenReturn(Optional.of(challenge))
        whenever(jwtService.generateAccessToken(accountId)).thenReturn("access-token")
        whenever(refreshTokenService.issue(accountId)).thenReturn("refresh-token")

        val response = controller.completeProfile(
            accountId,
            accountId,
            AccountController.AccountProfileRequest(
                AccountType.KUSBF,
                "Student",
                "student@university.ac.kr",
                1L,
                "20260002",
                ProfileGender.FEMALE,
                "010-9876-5432"
            )
        )

        assertThat(response.body).isNotNull
        assertThat(response.body!!.data?.universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.PENDING)
        assertThat(response.body!!.data?.schoolEmailVerification?.challengeId)
            .isEqualTo("challenge-id")
    }
}
