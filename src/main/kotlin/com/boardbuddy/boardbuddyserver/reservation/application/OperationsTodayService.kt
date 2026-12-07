package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/**
 * What a manager has to deal with today, counted on the server so the operations center can show
 * it without opening every screen. Completion is automatic, so there is no "missed completion" count.
 */
@Service
class OperationsTodayService(
    private val access: SeasonPassService,
    private val applications: MembershipApplicationRepository,
    private val bookings: ReservationBookingRepository,
    private val charges: StayChargeRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun today(managerId: Long, crewId: Long): Today {
        access.requireManager(managerId, crewId)
        val today = LocalDate.now(clock.withZone(ReservationBookingService.KST))
        return Today(
            date = today,
            pendingJoinRequests = applications.countByCrewIdAndStatus(crewId, MembershipApplicationStatus.PENDING),
            unpaidCharges = charges.countUnpaidStayCharges(crewId, null) + charges.countUnpaidPassCharges(crewId, null),
            pendingGuestApprovals = bookings.countPendingApprovalsFrom(crewId, today),
            staysTonight = bookings.countForCrewOn(crewId, today, ReservationStatus.CONFIRMED)
        )
    }

    /** One member's unpaid items, for the manager-only member detail. */
    @Transactional(readOnly = true)
    fun memberUnpaid(managerId: Long, crewId: Long, accountId: Long): Long {
        access.requireManager(managerId, crewId)
        return charges.countUnpaidStayCharges(crewId, accountId) + charges.countUnpaidPassCharges(crewId, accountId)
    }

    data class Today(
        val date: LocalDate,
        val pendingJoinRequests: Long,
        val unpaidCharges: Long,
        val pendingGuestApprovals: Long,
        val staysTonight: Long
    )
}
