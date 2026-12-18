package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountErasureStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInviteLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationCancellationService
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseService
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.time.Clock
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class AccountDeletionServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var accountProfileRepository: AccountProfileRepository
    @Mock lateinit var socialIdentityRepository: SocialIdentityRepository
    @Mock lateinit var verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository
    @Mock lateinit var phoneVerificationChallengeRepository: PhoneVerificationChallengeRepository
    @Mock lateinit var schoolEmailVerificationChallengeRepository: SchoolEmailVerificationChallengeRepository
    @Mock lateinit var crewMembershipRepository: CrewMembershipRepository
    @Mock lateinit var membershipApplicationRepository: MembershipApplicationRepository
    @Mock lateinit var crewEventManagerAssignmentRepository: CrewEventManagerAssignmentRepository
    @Mock lateinit var reservationBookingRepository: ReservationBookingRepository
    @Mock lateinit var eventParticipantRepository: EventParticipantRepository
    @Mock lateinit var organizerGroupMembershipRepository: EventOrganizerGroupMembershipRepository
    @Mock lateinit var organizerGroupInvitationRepository: EventOrganizerGroupInvitationRepository
    @Mock lateinit var organizerGroupInviteLinkRepository: EventOrganizerGroupInviteLinkRepository
    @Mock lateinit var accountErasureStore: AccountErasureStore
    @Mock lateinit var cancellations: ReservationCancellationService
    @Mock lateinit var seasonHouses: SeasonHouseService
    @Mock lateinit var clock: Clock
    @Mock lateinit var appleSignInTokens: AppleSignInTokenService

    @InjectMocks lateinit var service: AccountDeletionService

    @Test
    fun deletionErasesReusableIdentityAndLeavesAnAnonymousTombstone() {
        val account = Account(
            id = 42,
            status = AccountStatus.ACTIVE,
            userType = AccountType.KUSBF,
            universityVerificationStatus = UniversityVerificationStatus.VERIFIED,
            isPlatformAdmin = true
        )
        whenever(accountRepository.findForCrewJoin(42)).thenReturn(Optional.of(account))
        whenever(
            crewMembershipRepository.existsByAccountAndStatusAndRoleIn(
                account,
                CrewMembershipStatus.ACTIVE,
                listOf(CrewRole.CREW_CAPTAIN)
            )
        ).thenReturn(false)
        whenever(crewMembershipRepository.findAllByAccountIdAndStatus(42, CrewMembershipStatus.ACTIVE))
            .thenReturn(emptyList())
        whenever(membershipApplicationRepository.findAllByAccountOrderByCreatedAtDesc(account)).thenReturn(emptyList())
        whenever(reservationBookingRepository.findAllPersonalBookings(42)).thenReturn(emptyList())
        whenever(eventParticipantRepository.findAllByAccountIdOrderByJoinedAtAsc(42)).thenReturn(emptyList())
        whenever(crewEventManagerAssignmentRepository.findByAccountId(42)).thenReturn(emptyList())
        whenever(organizerGroupMembershipRepository.findByAccountId(42)).thenReturn(emptyList())
        whenever(organizerGroupInvitationRepository.findAllByInvitedAccountIdOrderByCreatedAtAsc(42))
            .thenReturn(emptyList())
        whenever(organizerGroupInviteLinkRepository.findAllByCreatedByAccountIdOrderByCreatedAtAsc(42))
            .thenReturn(emptyList())
        whenever(accountProfileRepository.existsById(42)).thenReturn(true)

        service.deleteForFreshSignup(42)

        assertThat(account.status).isEqualTo(AccountStatus.DELETED)
        assertThat(account.userType).isEqualTo(AccountType.GENERAL)
        assertThat(account.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
        assertThat(account.isPlatformAdmin).isFalse()
        verify(accountErasureStore).deleteNotificationEndpoints(42)
        verify(accountErasureStore).deleteRefreshSessions(42)
        verify(schoolEmailVerificationChallengeRepository).deleteAllByAccountId(42)
        verify(phoneVerificationChallengeRepository).deleteAllByRequestedAccountId(42)
        verify(verifiedPhoneIdentityRepository).deleteByAccountId(42)
        verify(appleSignInTokens).revokeOnErasure(42)
        verify(socialIdentityRepository).deleteAllByAccountId(42)
        verify(accountProfileRepository).deleteById(42)
    }

    @Test
    fun activeCaptainMustTransferRoleBeforeDeletion() {
        val account = Account(id = 42, status = AccountStatus.ACTIVE)
        whenever(accountRepository.findForCrewJoin(42)).thenReturn(Optional.of(account))
        whenever(
            crewMembershipRepository.existsByAccountAndStatusAndRoleIn(
                account,
                CrewMembershipStatus.ACTIVE,
                listOf(CrewRole.CREW_CAPTAIN)
            )
        ).thenReturn(true)

        assertThatThrownBy { service.deleteForFreshSignup(42) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Transfer the crew captain role")

        verifyNoInteractions(socialIdentityRepository, accountErasureStore)
        assertThat(account.status).isEqualTo(AccountStatus.ACTIVE)
    }
}
