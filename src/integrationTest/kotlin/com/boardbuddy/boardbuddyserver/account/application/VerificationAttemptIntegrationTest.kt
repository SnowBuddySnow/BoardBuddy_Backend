package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationChallenge
import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationPurpose
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.support.concurrentRequests
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest(properties = [
    "boardbuddy.background-jobs.enabled=false",
    "boardbuddy.auth.phone-verification.max-attempts=1",
    "boardbuddy.auth.school-email-verification.max-attempts=1"
])
class VerificationAttemptIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("verification_attempt")
        @JvmStatic @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var phones: PhoneVerificationChallengeRepository
    @Autowired lateinit var emails: SchoolEmailVerificationChallengeRepository
    @Autowired lateinit var phoneService: PhoneVerificationService
    @Autowired lateinit var emailService: SchoolEmailVerificationService

    // Two separate transactions share one remaining attempt. No sender or external identity is used.
    private fun checkLastAttempt(invalidCode: Class<out Throwable>, confirm: () -> Unit) {
        val outcomes = concurrentRequests(List(2) { { runCatching(confirm).exceptionOrNull()?.javaClass?.name } })
        assertThat(outcomes).containsExactlyInAnyOrder(invalidCode.name, IllegalStateException::class.java.name)
    }

    @Test
    fun phoneChallengesSerializeTheLastAttempt() {
        val id = accounts.save(Account(status = AccountStatus.PENDING_PROFILE)).id!!
        for (purpose in listOf(PhoneVerificationPurpose.ACCOUNT_SIGNUP, PhoneVerificationPurpose.GUEST_SEASON_BOOKING)) {
            val challenge = phones.saveAndFlush(PhoneVerificationChallenge(
                id = UUID.randomUUID().toString(), purpose = purpose, requestedAccountId = id,
                normalizedPhoneNumber = "010-0000-1234", codeHash = "0".repeat(64),
                createdAt = LocalDateTime.now(), expiresAt = LocalDateTime.now().plusDays(1)
            ))
            checkLastAttempt(InvalidPhoneVerificationCodeException::class.java) {
                if (purpose == PhoneVerificationPurpose.ACCOUNT_SIGNUP) {
                    phoneService.confirm(id, challenge.id, "000000")
                } else {
                    phoneService.confirmGuestVerification(challenge.id, "000000", id)
                }
            }
            assertThat(phones.findById(challenge.id).orElseThrow().failedAttempts).isEqualTo(1)
        }
    }

    @Test
    fun schoolEmailChallengesSerializeTheLastAttempt() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE))
        val school = schools.save(School(name = "Verification school"))
        val challenge = emails.saveAndFlush(SchoolEmailVerificationChallenge(
            id = UUID.randomUUID().toString(), account = account, school = school, email = "member@example.org",
            codeHash = "0".repeat(64), tokenHash = "1".repeat(64), expiresAt = LocalDateTime.now().plusDays(1)
        ))
        checkLastAttempt(InvalidSchoolEmailVerificationCodeException::class.java) {
            emailService.confirmCode(account.id!!, challenge.id, "000000")
        }
        assertThat(emails.findById(challenge.id).orElseThrow().failedAttempts).isEqualTo(1)
    }
}
