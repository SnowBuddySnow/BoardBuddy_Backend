package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountErasureStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerGroupInvitationStatus
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInviteLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationCancellationService
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationSchedule
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseService
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId

private val KST: ZoneId = ZoneId.of("Asia/Seoul")

@Service
class AccountDeletionService(
    private val accountRepository: AccountRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val socialIdentityRepository: SocialIdentityRepository,
    private val verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository,
    private val phoneVerificationChallengeRepository: PhoneVerificationChallengeRepository,
    private val schoolEmailVerificationChallengeRepository: SchoolEmailVerificationChallengeRepository,
    private val crewMembershipRepository: CrewMembershipRepository,
    private val membershipApplicationRepository: MembershipApplicationRepository,
    private val crewEventManagerAssignmentRepository: CrewEventManagerAssignmentRepository,
    private val reservationBookingRepository: ReservationBookingRepository,
    private val eventParticipantRepository: EventParticipantRepository,
    private val organizerGroupMembershipRepository: EventOrganizerGroupMembershipRepository,
    private val organizerGroupInvitationRepository: EventOrganizerGroupInvitationRepository,
    private val organizerGroupInviteLinkRepository: EventOrganizerGroupInviteLinkRepository,
    private val accountErasureStore: AccountErasureStore,
    private val cancellations: ReservationCancellationService,
    private val seasonHouses: SeasonHouseService,
    private val clock: Clock,
    private val appleSignInTokens: AppleSignInTokenService
) {

    @Transactional
    fun deleteForFreshSignup(accountId: Long) {
        val account = requireAccount(accountId)
        erase(account, rejectActiveCaptain = true)
    }

    @Transactional
    fun eraseLegacyDeletedAccount(accountId: Long) {
        val account = requireAccount(accountId)
        if (account.status != AccountStatus.DELETED) {
            throw IllegalStateException("Only a deleted account can be cleaned up during login")
        }
        erase(account, rejectActiveCaptain = false)
    }

    private fun erase(account: Account, rejectActiveCaptain: Boolean) {
        val accountId = account.id ?: throw IllegalStateException("Persisted account ID is required")
        if (rejectActiveCaptain && crewMembershipRepository.existsByAccountAndStatusAndRoleIn(
                account,
                CrewMembershipStatus.ACTIVE,
                listOf(CrewRole.CREW_CAPTAIN)
            )
        ) {
            throw IllegalStateException("Transfer the crew captain role before deleting this account")
        }

        val now = LocalDateTime.now()
        crewMembershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .forEach { it.leave(now) }
        membershipApplicationRepository.findAllByAccountOrderByCreatedAtDesc(account)
            .filter { it.status == MembershipApplicationStatus.PENDING }
            .forEach { it.cancel(now) }
        cancelUpcomingOwnStays(account, accountId)
        eventParticipantRepository.findAllByAccountIdOrderByJoinedAtAsc(accountId)
            .filter { it.status != ParticipantStatus.CANCELLED && it.status != ParticipantStatus.REMOVED }
            .forEach { it.cancel() }

        crewEventManagerAssignmentRepository.deleteAll(crewEventManagerAssignmentRepository.findByAccountId(accountId))
        organizerGroupMembershipRepository.deleteAll(organizerGroupMembershipRepository.findByAccountId(accountId))
        organizerGroupInvitationRepository.findAllByInvitedAccountIdOrderByCreatedAtAsc(accountId)
            .filter { it.status == OrganizerGroupInvitationStatus.PENDING }
            .forEach { it.revoke(now) }
        organizerGroupInviteLinkRepository.findAllByCreatedByAccountIdOrderByCreatedAtAsc(accountId)
            .filter { it.isAvailable(now) }
            .forEach { it.revoke(now) }

        accountErasureStore.deleteNotificationEndpoints(accountId)
        accountErasureStore.deleteRefreshSessions(accountId)
        accountErasureStore.deleteConsentDrafts(accountId)
        schoolEmailVerificationChallengeRepository.deleteAllByAccountId(accountId)
        phoneVerificationChallengeRepository.deleteAllByRequestedAccountId(accountId)
        verifiedPhoneIdentityRepository.deleteByAccountId(accountId)
        // Apple is told after the deletion commits (App Store guideline 5.1.1(v)).
        appleSignInTokens.revokeOnErasure(accountId)
        socialIdentityRepository.deleteAllByAccountId(accountId)
        if (accountProfileRepository.existsById(accountId)) {
            accountProfileRepository.deleteById(accountId)
        }

        account.delete()
    }

    /**
     * Past and completed stays, and tonight's stay once its cancellation cutoff has passed, stay on record (used nights, charges, rosters). Upcoming stays the
     * member would have attended go through the shared cancel path, so the seat is offered to the
     * waitlist and unpaid charges are cleared. Guests' own bookings are theirs and are left alone.
     */
    private fun cancelUpcomingOwnStays(account: Account, accountId: Long) {
        val own = reservationBookingRepository.findAllPersonalBookings(accountId).filter {
            it.participantAccount?.id == accountId && it.isActive() && !it.stayCompleted
        }
        if (own.isEmpty()) return
        val nowKst = LocalDateTime.ofInstant(clock.instant(), KST)
        val today = nowKst.toLocalDate()
        // Tonight's confirmed stay is released only while the member could still cancel it themselves;
        // past the cutoff it has effectively started. A waiting or pending booking holds no seat and is
        // always withdrawn, as the member could do themselves.
        val upcoming = own.filter {
            val date = it.reservationDay.reservationDate
            date.isAfter(today) || (date == today && (!it.isConfirmed() ||
                ReservationSchedule.cancellationAllowed(it.reservationDay.seasonHouse, date, nowKst)))
        }
        upcoming.groupBy { it.reservationDay.id!! }.toSortedMap().forEach { (dayId, bookings) ->
            val day = cancellations.lockDay(dayId)
            val ids = bookings.mapNotNull { booking ->
                day.findBooking(booking.id!!).orElse(null)?.takeIf { it.isActive() && !it.stayCompleted }?.id
            }
            if (ids.isNotEmpty()) {
                cancellations.cancelLocked(
                    day, ids, account, allowManagerOverride = true,
                    guaranteedByCrew = seasonHouses.guaranteedCapacityMap(day.seasonHouse.id!!)
                )
            }
        }
    }

    private fun requireAccount(accountId: Long): Account {
        return accountRepository.findForCrewJoin(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
    }
}
