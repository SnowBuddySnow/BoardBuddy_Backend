package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

@Service
class SeasonPassService(
    private val memberships: CrewMembershipRepository,
    private val passes: SeasonPassRepository,
    private val bookings: ReservationBookingRepository,
    private val audit: com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository,
    private val accounts: com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository,
    private val clock: Clock,
    private val days: com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository,
    private val houseCrews: com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
) {
    companion object {
        const val STAY_POLICY_VERSION = 1
        /** Default pass period when none is given: October 1 through March 31 of the next year. */
        const val SEASON_START_MONTH = 10
        const val SEASON_END_MONTH = 3
    }

    fun requireManager(accountId: Long, crewId: Long) {
        if (memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
                .none { it.crew.id == crewId && it.hasManagerAccess() }) throw ForbiddenException("크루 운영진만 관리할 수 있습니다.")
    }

    private fun member(crewId: Long, accountId: Long) = memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
        .firstOrNull { it.crew.id == crewId } ?: throw ForbiddenException("소속 크루의 부원만 이용할 수 있습니다.")

    // Lock the stable membership even when no pass exists. Concurrent reservations on different
    // dates and pass edits then share one quota mutex; all callers are inside a transaction.
    fun canConfirm(crewId: Long, accountId: Long, date: LocalDate): Boolean {
        val membership = memberships.lockActiveMember(crewId, accountId).orElse(null) ?: return false
        val registered = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!)
        if (registered.isEmpty()) return true
        val pass = registered.firstOrNull { date >= it.startsOn && date <= it.endsOn } ?: return false
        return pass.totalNights?.let { bookings.countPassCommitted(crewId, accountId, pass.startsOn, pass.endsOn) < it } ?: true
    }

    fun findActivePassForDate(crewId: Long, accountId: Long, date: LocalDate): SeasonPass? {
        val membership = memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .firstOrNull { it.crew.id == crewId } ?: return null
        return passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!)
            .firstOrNull { date >= it.startsOn && date <= it.endsOn }
    }

    @Transactional(readOnly = true)
    fun summary(viewerId: Long, crewId: Long, accountId: Long): Summary {
        if (viewerId != accountId) requireManager(viewerId, crewId)
        val membership = member(crewId, accountId)
        val registered = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!)
        val today = LocalDate.now(clock)
        val pass = registered.firstOrNull { today >= it.startsOn && today <= it.endsOn }
            ?: registered.filter { it.startsOn > today }.minByOrNull { it.startsOn }
            ?: registered.firstOrNull() ?: return Summary(false, paygPerNightFeeKrw = paygNightFee(crewId))
        val committed = bookings.countPassCommitted(crewId, accountId, pass.startsOn, pass.endsOn)
        val used = bookings.countPassCompleted(crewId, accountId, pass.startsOn, pass.endsOn, today)
        return Summary(true, pass.name, pass.startsOn, pass.endsOn, pass.totalNights,
            used, committed - used, pass.totalNights?.let { maxOf(0, it.toLong() - committed) },
            pass.passType, if (pass.passType == SeasonPassType.PAYG) paygNightFee(crewId) else pass.perNightFeeKrw, paygNightFee(crewId))
    }

    fun paygNightFee(crewId: Long): Int = houseCrews.findByCrewIdAndStatus(crewId,
        com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus.ACTIVE).map { it.paygPerNightFeeKrw }.orElse(0)

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun update(managerId: Long, crewId: Long, accountId: Long, command: PassCommand): Summary {
        requireManager(managerId, crewId)
        require(command.name.isNotBlank() && command.name.length <= 60) { "이용권 이름을 입력해 주세요." }
        require((command.startsOn == null) == (command.endsOn == null)) { "이용 기간은 시작일과 종료일을 함께 전달해 주세요." }
        require(command.totalNights == null || command.totalNights in 1..366) { "이용 가능 박수를 확인해 주세요." }
        val membership = memberships.lockActiveMember(crewId, accountId).orElseThrow { ForbiddenException("소속 부원이 아닙니다.") }
        val registered = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!)
        val today = LocalDate.now(clock)
        // Older clients may still provide an explicit period. Date-free edits retain the
        // active/upcoming pass, so a name or quota change never resets committed nights.
        val existing = if (command.startsOn != null) {
            registered.firstOrNull { it.startsOn == command.startsOn && it.endsOn == command.endsOn }
        } else {
            registered.firstOrNull { today >= it.startsOn && today <= it.endsOn }
                ?: registered.filter { it.startsOn > today }.minByOrNull { it.startsOn }
        }
        val passType = command.passType ?: existing?.passType ?: SeasonPassType.ALLOWANCE
        require(passType != SeasonPassType.PAYG || command.totalNights == null) { "방문형 이용권에는 선불 박수를 설정할 수 없습니다." }
        // Reservation season: October 1 – March 31. January–March belong to the season that began the
        // previous October; from April a new pass targets the coming season.
        val seasonYear = if (today.monthValue <= SEASON_END_MONTH) today.year - 1 else today.year
        val seasonStart = LocalDate.of(seasonYear, SEASON_START_MONTH, 1)
        // Legacy passes could expire mid-season. Renewal starts after that window
        // rather than overlapping it, while preserving its historical accounting.
        val afterExpired = registered.filter { it.endsOn < today }.maxOfOrNull { it.endsOn }?.plusDays(1) ?: seasonStart
        val startsOn = command.startsOn ?: existing?.startsOn ?: maxOf(seasonStart, afterExpired)
        val endsOn = command.endsOn ?: existing?.endsOn ?: LocalDate.of(seasonYear + 1, SEASON_END_MONTH, 31)
        require(startsOn <= endsOn && endsOn <= startsOn.plusYears(1)) { "이용 기간은 1년 이내로 설정해 주세요." }
        require(registered.none { it.id != existing?.id && it.startsOn <= endsOn && it.endsOn >= startsOn }) {
            "기존 이용권과 기간이 겹칠 수 없습니다."
        }
        val pass = existing ?: SeasonPass(membership = membership, name = command.name.trim(), startsOn = startsOn,
            endsOn = endsOn, totalNights = command.totalNights, updatedBy = managerId, updatedAt = LocalDateTime.now(clock))
        pass.name = command.name.trim(); pass.totalNights = command.totalNights; pass.passType = passType
        pass.updatedBy = managerId; pass.updatedAt = LocalDateTime.now(clock)
        passes.saveAndFlush(pass)
        audit.save(com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog(managerAccount = accounts.getReferenceById(managerId),
            targetAccount = membership.account, actionType = "SEASON_PASS_UPDATED",
            reason = "crew=$crewId pass=${pass.id} ${pass.startsOn}~${pass.endsOn} allowance=${pass.totalNights ?: "unlimited"} name=${pass.name} type=${pass.passType}"))
        return summary(managerId, crewId, accountId)
    }

    /**
     * Kept for clients released before automatic completion: a confirmed stay is completed once
     * its night has passed whatever this flag says (see [ReservationBooking.isStayCompleted]).
     */
    @Transactional
    fun complete(managerId: Long, crewId: Long, reservationId: Long, completed: Boolean) {
        requireManager(managerId, crewId)
        val dayId = days.findDayIdByBookingId(reservationId) ?: throw IllegalArgumentException("Reservation not found")
        days.lockById(dayId).orElseThrow { IllegalArgumentException("Reservation day not found") }
        val booking = bookings.lockForCompletion(reservationId).orElseThrow { IllegalArgumentException("예약을 찾을 수 없습니다.") }
        require(booking.bookingCrew.id == crewId && booking.status == ReservationStatus.CONFIRMED) { "해당 크루의 확정 예약만 처리할 수 있습니다." }
        require(booking.reservationDay.reservationDate < LocalDate.now(clock)) { "숙박일이 지난 후 이용 완료를 확인해 주세요." }
        if (booking.stayCompleted == completed) return
        audit.save(com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog(managerAccount = accounts.getReferenceById(managerId),
            targetAccount = booking.participantAccount ?: booking.requestedByAccount,
            seasonHouseId = booking.reservationDay.seasonHouse.id,
            actionType = "STAY_COMPLETION_UPDATED",
            reason = "crew=$crewId reservation=$reservationId completed=${booking.stayCompleted}->$completed"))
        booking.stayCompleted = completed
        booking.stayCompletedBy = managerId
        booking.stayCompletedAt = LocalDateTime.now(clock)
    }

    data class PassCommand(val name: String, val startsOn: LocalDate? = null, val endsOn: LocalDate? = null, val totalNights: Int?, val passType: SeasonPassType? = null)
    data class Summary(val registered: Boolean, val name: String? = null, val startsOn: LocalDate? = null,
        val endsOn: LocalDate? = null, val totalNights: Int? = null, val usedNights: Long = 0,
        val reservedNights: Long = 0, val remainingNights: Long? = null,
        val passType: SeasonPassType = SeasonPassType.ALLOWANCE, val perNightFeeKrw: Int = 0,
        val paygPerNightFeeKrw: Int = 0)
}
