package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.NullSource
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.context.annotation.Import
import org.springframework.dao.OptimisticLockingFailureException
import java.time.LocalDateTime

@DataJpaTest(properties = [
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
    "spring.datasource.url=jdbc:h2:mem:signup-policy;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
    "boardbuddy.school-management.developer-account-ids=99"
])
@Import(AccountService::class, PhoneSharingConsentService::class, SignupPolicyService::class, SchoolManagementDeveloperAccess::class, AccountServiceTest.Config::class)
class SignupPolicyServiceTest {
    @Resource lateinit var service: SignupPolicyService
    @Resource lateinit var accountService: AccountService
    @Resource lateinit var accounts: AccountRepository
    @Resource lateinit var profiles: AccountProfileRepository
    @Resource lateinit var schools: SchoolRepository
    @Resource lateinit var phones: VerifiedPhoneIdentityRepository

    @Test
    fun defaultsPauseRegularSignupAndKeepStudentSignupOpen() {
        assertThat(service.get()).isEqualTo(SignupPolicyService.Snapshot(false, true, null))
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = AccountType::class, names = ["REGULAR", "GENERAL"])
    fun regularSignupCannotBypassThePauseUsingALegacyOrMissingType(type: AccountType?) {
        val account = accounts.saveAndFlush(Account())
        assertThatThrownBy { accountService.completeProfile(account.id!!, command(type)) }
            .isInstanceOf(ForbiddenException::class.java).hasMessageContaining("일반회원 신규 가입")
        assertThat(account.status).isEqualTo(AccountStatus.PENDING_PROFILE)
        assertThat(profiles.existsById(account.id!!)).isFalse()
    }

    @Test
    fun studentsCanStillCompleteSignup() {
        val account = accounts.saveAndFlush(Account())
        val school = schools.saveAndFlush(School(name = "Student University"))
        verifyPhone(account)
        val profile = accountService.completeProfile(account.id!!, command(AccountType.KUSBF, school.id))
        assertThat(profile.account.userType).isEqualTo(AccountType.KUSBF)
        assertThat(profile.account.status).isEqualTo(AccountStatus.ACTIVE)
    }

    @Test
    fun developerCanPauseStudentsAndReopenRegularSignupIndependently() {
        val closed = service.update(99L, AccountType.KUSBF, false, null)
        assertThat(closed.studentEnabled).isFalse()
        assertThat(closed.regularEnabled).isFalse()
        val account = accounts.saveAndFlush(Account())
        assertThatThrownBy { accountService.completeProfile(account.id!!, command(AccountType.KUSBF)) }
            .isInstanceOf(ForbiddenException::class.java).hasMessageContaining("학생 신규 가입")
    }

    @Test
    fun reopeningRegularSignupTakesEffectForTheNextCompletionRequest() {
        val opened = service.update(99L, AccountType.REGULAR, true, null)
        assertThat(opened.version).isNotNull()
        assertThat(service.get().regularEnabled).isTrue()
        val account = accounts.saveAndFlush(Account())
        verifyPhone(account)
        assertThat(accountService.completeProfile(account.id!!, command(AccountType.REGULAR)).account.isActive()).isTrue()
    }

    @Test
    fun nonDevelopersCannotChangeThePolicy() {
        assertThatThrownBy { service.update(2L, AccountType.REGULAR, true, null) }
            .isInstanceOf(ForbiddenException::class.java)
        assertThat(service.get().regularEnabled).isFalse()
    }

    @Test
    fun anUnconfirmedProfileTypeCannotBeUsedAsAnAdminPolicyKey() {
        assertThatThrownBy { service.update(99L, AccountType.GENERAL, true, null) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun staleDeveloperScreensCannotOverwriteANewerPolicy() {
        val first = service.update(99L, AccountType.REGULAR, true, null)
        service.update(99L, AccountType.KUSBF, false, first.version)
        assertThatThrownBy { service.update(99L, AccountType.REGULAR, false, first.version) }
            .isInstanceOf(OptimisticLockingFailureException::class.java)
        assertThat(service.get().regularEnabled).isTrue()
        assertThat(service.get().studentEnabled).isFalse()
    }

    @Test
    fun existingActiveMembersCanConfirmTheirLegacyTypeWhileSignupIsClosed() {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        profiles.saveAndFlush(AccountProfile(account = account, displayName = "Existing member", gender = ProfileGender.MALE))
        accountService.confirmProfileType(account.id!!, ProfileTypeConfirmationCommand(AccountType.REGULAR, null, null, null, null))
        assertThat(account.userType).isEqualTo(AccountType.REGULAR)
        assertThat(account.isActive()).isTrue()
    }

    @Test
    fun existingRegularSocialAccountsRemainUsableAfterSignupIsPaused() {
        val opened = service.update(99L, AccountType.REGULAR, true, null)
        val social = SocialAccountCommand(SocialLoginProvider.KAKAO, "existing-regular", null, null)
        val account = accountService.registerOrFindSocialAccount(social)
        verifyPhone(account)
        accountService.completeProfile(account.id!!, command(AccountType.REGULAR))
        service.update(99L, AccountType.REGULAR, false, opened.version)
        val found = accountService.registerOrFindSocialAccount(social)
        assertThat(found.id).isEqualTo(account.id)
        assertThat(found.isActive()).isTrue()
        assertThat(found.userType).isEqualTo(AccountType.REGULAR)
    }

    private fun command(type: AccountType?, schoolId: Long? = null) = AccountProfileCommand(
        type, "Signup User", null, schoolId, "001234", ProfileGender.MALE, "010-1234-5678"
    )

    private fun verifyPhone(account: Account) {
        phones.saveAndFlush(VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = "+821012345678", verifiedAt = LocalDateTime.now()))
    }
}
