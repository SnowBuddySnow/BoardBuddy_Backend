package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentCaptor
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.Mockito.lenient
import org.mockito.kotlin.doThrow
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class SignupAuditServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var accountProfileRepository: AccountProfileRepository
    @Mock lateinit var socialIdentityRepository: SocialIdentityRepository
    @Mock lateinit var verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository
    @Mock lateinit var refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
    @Mock lateinit var jwtService: FoundationJwtService
    @Mock lateinit var developerAccess: SchoolManagementDeveloperAccess
    @Mock lateinit var accountDeletionService: AccountDeletionService
    @Mock lateinit var transactionManager: PlatformTransactionManager
    @InjectMocks lateinit var service: SignupAuditService

    @BeforeEach
    fun runTransactionsInline() {
        lenient().`when`(transactionManager.getTransaction(any())).thenReturn(SimpleTransactionStatus())
    }

    @Test
    fun developerCreatesIsolatedPendingAccountWithSyntheticPhone() {
        whenever(developerAccess.isDeveloper(7L)).thenReturn(true)
        whenever(accountRepository.save(any<Account>())).thenAnswer { invocation ->
            invocation.getArgument<Account>(0).also { it.id = 42L }
        }
        whenever(verifiedPhoneIdentityRepository.findByNormalizedPhoneNumber(any()))
            .thenReturn(Optional.empty())
        whenever(jwtService.generateAccessToken(42L)).thenReturn("audit-access")
        whenever(refreshTokenService.issue(42L)).thenReturn("audit-refresh")

        val result = service.create(7L)

        assertThat(result.accountId).isEqualTo(42L)
        assertThat(result.phoneNumber).matches("0109\\d{7}")
        assertThat(result.accessToken).isEqualTo("audit-access")

        val socialCaptor = ArgumentCaptor.forClass(SocialIdentity::class.java)
        verify(socialIdentityRepository).save(socialCaptor.capture())
        assertThat(socialCaptor.value.provider).isEqualTo(SocialLoginProvider.KAKAO)
        assertThat(socialCaptor.value.providerUserId).startsWith("signup-audit:")

        val phoneCaptor = ArgumentCaptor.forClass(VerifiedPhoneIdentity::class.java)
        verify(verifiedPhoneIdentityRepository).save(phoneCaptor.capture())
        assertThat(phoneCaptor.value.normalizedPhoneNumber).matches("\\+82109\\d{7}")
    }

    @Test
    fun nonDeveloperCannotCreateAuditAccount() {
        whenever(developerAccess.isDeveloper(8L)).thenReturn(false)

        assertThatThrownBy { service.create(8L) }
            .isInstanceOf(ForbiddenException::class.java)
        verify(accountRepository, never()).save(any())
    }

    @Test
    fun cleanupRefusesAnAccountWithoutAuditIdentityMarker() {
        val account = Account(id = 42L)
        val realIdentity = SocialIdentity(
            account = account,
            provider = SocialLoginProvider.KAKAO,
            providerUserId = "123456789"
        )
        whenever(developerAccess.isDeveloper(7L)).thenReturn(true)
        whenever(accountRepository.findById(42L)).thenReturn(Optional.of(account))
        whenever(socialIdentityRepository.findAllByAccountId(42L)).thenReturn(listOf(realIdentity))

        assertThatThrownBy { service.delete(7L, 42L) }
            .isInstanceOf(ForbiddenException::class.java)
        verify(accountRepository, never()).delete(any())
    }

    @Test
    fun developerCanCleanupCompletedAuditAccount() {
        val account = Account(id = 42L)
        val auditIdentity = SocialIdentity(
            account = account,
            provider = SocialLoginProvider.KAKAO,
            providerUserId = "signup-audit:test"
        )
        whenever(developerAccess.isDeveloper(7L)).thenReturn(true)
        whenever(accountRepository.findById(42L)).thenReturn(Optional.of(account))
        whenever(socialIdentityRepository.findAllByAccountId(42L)).thenReturn(listOf(auditIdentity))
        whenever(accountProfileRepository.existsById(42L)).thenReturn(true)
        whenever(verifiedPhoneIdentityRepository.findByAccountId(42L)).thenReturn(Optional.empty())

        service.delete(7L, 42L)

        verify(accountProfileRepository).deleteById(42L)
        verify(socialIdentityRepository).deleteAll(listOf(auditIdentity))
        verify(accountRepository).delete(account)
        verify(accountDeletionService, never()).deleteForFreshSignup(any())
    }

    @Test
    fun auditAccountWithActivityHistoryIsWithdrawnInsteadOfDeleted() {
        val account = Account(id = 42L)
        val auditIdentity = SocialIdentity(
            account = account,
            provider = SocialLoginProvider.KAKAO,
            providerUserId = "signup-audit:test"
        )
        whenever(developerAccess.isDeveloper(7L)).thenReturn(true)
        whenever(accountRepository.findById(42L)).thenReturn(Optional.of(account))
        whenever(socialIdentityRepository.findAllByAccountId(42L)).thenReturn(listOf(auditIdentity))
        whenever(verifiedPhoneIdentityRepository.findByAccountId(42L)).thenReturn(Optional.empty())
        doThrow(DataIntegrityViolationException("fk_reservation_account")).whenever(accountRepository).flush()

        service.delete(7L, 42L)

        verify(accountDeletionService).deleteForFreshSignup(42L)
    }
}
