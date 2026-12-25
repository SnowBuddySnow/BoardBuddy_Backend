package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.application.PhoneSharingConsentService
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService

@Service
class CrewMemberRemovalService(
    private val accounts: AccountRepository,
    private val memberships: CrewMembershipRepository,
    private val bookings: ReservationBookingRepository,
    private val passes: SeasonPassRepository,
    private val charges: StayChargeRepository,
    private val audit: ManagerActionLogRepository,
    private val phoneSharing: PhoneSharingConsentService,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun impact(actorId: Long, crewId: Long, membershipId: Long): Impact {
        val target = memberships.findById(membershipId).orElseThrow { ResourceNotFoundException("크루 소속을 찾을 수 없습니다.") }
        val actor = actor(actorId, crewId, false)
        authorize(actor, target, crewId)
        return describe(target)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun remove(actorId: Long, crewId: Long, membershipId: Long, reason: String): Impact {
        require(reason.isNotBlank() && reason.trim().length <= 300) { "내보내기 사유를 1~300자로 입력해 주세요." }
        val targetAccountId = memberships.findAccountIdForMembership(membershipId, crewId)
            ?: throw ResourceNotFoundException("크루 소속을 찾을 수 없습니다.")
        if (actorId == targetAccountId) throw ForbiddenException("본인은 계정 관리의 크루 탈퇴를 이용해 주세요.")
        // Join/rejoin uses the same account lock. The immutable membership ID prevents an old
        // request from expelling a newly joined membership on retry.
        accounts.findForCrewJoin(targetAccountId).orElseThrow()
        val actor = actor(actorId, crewId, true)
        val target = memberships.lockMembership(membershipId).orElseThrow()
        authorize(actor, target, crewId)
        val before = describe(target)
        if (target.status != CrewMembershipStatus.ACTIVE) return before
        require(before.futureReservationCount == 0) { "미래 숙박 예약·대기 ${before.futureReservationCount}건을 먼저 정리한 뒤 내보내 주세요." }
        target.remove(now())
        memberships.saveAndFlush(target)
        phoneSharing.endWithMembership(targetAccountId)
        audit.save(ManagerActionLog(managerAccount = actor.account, targetAccount = target.account,
            actionType = "CREW_MEMBER_REMOVED", reason = "crew=$crewId membership=$membershipId reason=${reason.trim()}"))
        return describe(target)
    }

    private fun actor(id: Long, crewId: Long, lock: Boolean): CrewMembership {
        val member = if (lock) memberships.lockActiveMember(crewId, id).orElse(null)
            else memberships.findAllByAccountIdAndStatus(id, CrewMembershipStatus.ACTIVE).firstOrNull { it.crew.id == crewId }
        if (member == null || !member.account.isActive() || !member.crew.isActive() || !member.hasManagerAccess()) {
            throw ForbiddenException("해당 크루의 운영진만 내보낼 수 있습니다.")
        }
        return member
    }

    private fun authorize(actor: CrewMembership, target: CrewMembership, crewId: Long) {
        if (target.crew.id != crewId) throw ResourceNotFoundException("해당 크루의 소속이 아닙니다.")
        if (actor.account.id == target.account.id) throw ForbiddenException("본인은 크루 탈퇴를 이용해 주세요.")
        if (target.role == CrewRole.CREW_CAPTAIN) throw ForbiddenException("크루장은 내보낼 수 없습니다.")
        if (actor.role != CrewRole.CREW_CAPTAIN && target.role != CrewRole.CREW_MEMBER) {
            throw ForbiddenException("매니저는 일반 멤버만 내보낼 수 있습니다.")
        }
    }

    private fun describe(target: CrewMembership): Impact {
        val all = bookings.findAllPersonalBookings(target.account.id!!).filter { it.bookingCrew.id == target.crew.id }
        val today = now().toLocalDate()
        val future = all.filter { it.isActive() && it.reservationDay.reservationDate >= today }
        val bookingIds = all.mapNotNull { it.id }
        val existingPasses = passes.findAllByMembershipIdOrderByStartsOnDesc(target.id!!)
        val passIds = existingPasses.mapNotNull { it.id }
        val settlements = (if (bookingIds.isEmpty()) emptyList() else charges.findAllByReservationIdIn(bookingIds)) +
            (if (passIds.isEmpty()) emptyList() else charges.findAllByMemberSeasonPassIdIn(passIds))
        return Impact(target.id!!, target.account.id!!, target.status != CrewMembershipStatus.ACTIVE,
            future.size, future.map { it.reservationDay.reservationDate }.distinct().sorted(),
            existingPasses.size, settlements.distinctBy { it.id }.count { it.paymentStatus == StayChargeStatus.UNPAID && it.isBillable() })
    }

    private fun now(): LocalDateTime = ZonedDateTime.now(clock).withZoneSameInstant(ReservationBookingService.KST).toLocalDateTime()
    data class Impact(val membershipId: Long, val accountId: Long, val alreadyRemoved: Boolean,
        val futureReservationCount: Int, val futureReservationDates: List<LocalDate>, val retainedPassCount: Int, val unpaidChargeCount: Int)
}
