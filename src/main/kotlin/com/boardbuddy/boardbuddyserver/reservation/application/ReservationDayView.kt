package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.WaitlistReason
import java.time.LocalDate
import java.time.LocalDateTime

data class ReservationDayView(
    val reservationDayId: Long?,
    val crewId: Long?,
    val seasonHouseId: Long? = null,
    val seasonHouseName: String? = null,
    val shared: Boolean = false,
    val reservationDate: LocalDate,
    val capacityLimited: Boolean?,
    val capacity: Int?,
    val confirmedCount: Long,
    val waitingCount: Long,
    val canManageReservations: Boolean,
    val crewSummaries: List<CrewDaySummary> = emptyList(),
    val reservations: List<ReservationBookingView>,
    val bookable: Boolean = false,
    val cancellable: Boolean? = null,
    val opensAt: LocalDateTime? = null,
    val unavailableReason: String? = null,
    /** REGULAR, LATE_AUTO or LATE_REVIEW while bookable. */
    val bookingMode: String? = null
) {
    companion object {
        fun from(
            reservationDay: ReservationDay,
            viewerCrewId: Long?,
            links: List<SeasonHouseCrew>,
            canManageReservations: Boolean,
            chargePayments: Map<Long, PaymentStatus> = emptyMap(),
            settlements: Map<Long, StayCharge> = emptyMap(),
            today: LocalDate = LocalDate.now(ReservationBookingService.KST)
        ): ReservationDayView {
            val house = reservationDay.seasonHouse
            val linksByCrewId = links.associateBy { it.crew.id }
            val summaries = links.map { link ->
                val cid = link.crew.id!!
                CrewDaySummary(
                    crewId = cid,
                    crewName = link.crew.name,
                    shortName = link.effectiveDisplayLabel(),
                    badgeColor = link.badgeColor.name,
                    guaranteedCapacity = link.guaranteedCapacity,
                    confirmedCount = reservationDay.confirmedCountForCrew(cid),
                    waitingCount = reservationDay.waitingCountForCrew(cid)
                )
            }
            return ReservationDayView(
                reservationDayId = reservationDay.id,
                crewId = viewerCrewId ?: links.firstOrNull()?.crew?.id,
                seasonHouseId = house.id,
                seasonHouseName = house.name,
                shared = links.size > 1,
                reservationDate = reservationDay.reservationDate,
                capacityLimited = house.capacityLimited,
                capacity = house.dailyCapacity,
                confirmedCount = reservationDay.confirmedCount(),
                waitingCount = reservationDay.waitingCount(),
                canManageReservations = canManageReservations,
                crewSummaries = summaries,
                reservations = reservationDay.bookings
                    .sortedWith(
                        compareBy<ReservationBooking> { it.status }
                            .thenBy(nullsLast()) { it.waitlistPosition }
                            .thenBy(nullsLast()) { it.createdAt }
                            .thenBy(nullsLast()) { it.id }
                    )
                    .map { booking ->
                        val bookingCrewId = booking.bookingCrew.id
                        val link = linksByCrewId[bookingCrewId]
                        val canSeePrivateDetails = canManageReservations && (viewerCrewId == null || bookingCrewId == viewerCrewId)
                        ReservationBookingView.from(
                            booking = booking,
                            includeManagementDetails = canSeePrivateDetails,
                            paymentStatus = if (canSeePrivateDetails) booking.id?.let { chargePayments[it] } else null,
                            settlement = if (canSeePrivateDetails) booking.id?.let { settlements[it] } else null,
                            crewLink = link,
                            today = today
                        )
                    }
            )
        }
    }

    data class CrewDaySummary(
        val crewId: Long,
        val crewName: String,
        val shortName: String,
        val badgeColor: String,
        val guaranteedCapacity: Int,
        val confirmedCount: Int,
        val waitingCount: Int
    )

    data class ReservationBookingView(
        val reservationId: Long?,
        val reservationCode: String?,
        val participantAccountId: Long?,
        val guestId: Long?,
        val requestedByAccountId: Long?,
        val crewId: Long? = null,
        val crewName: String? = null,
        val crewShortName: String? = null,
        val crewColor: String? = null,
        val status: ReservationStatus,
        val waitlistPosition: Int?,
        val waitlistReason: WaitlistReason? = null,
        val quotaOverridden: Boolean = false,
        val lateApplication: Boolean = false,
        val paymentStatus: PaymentStatus?,
        val managerMemo: String?,
        val memberRole: String? = null,
        val teachingRequested: Boolean = false,
        val participantName: String? = null,
        val participantGender: com.boardbuddy.boardbuddyserver.account.domain.ProfileGender? = null,
        val stayCompleted: Boolean = false,
        val settlementStatus: StayChargeStatus? = null,
        val settlementUpdatedAt: LocalDateTime? = null,
        // The same settlement fields the usage matrix shows, so both screens open one detail sheet.
        val settlementAmountKrw: Int? = null,
        val settlementDepositorName: String? = null,
        val settlementNote: String? = null,
        /** Only for the booking crew's managers, and only when the member agreed to share it. */
        val participantPhoneNumber: String? = null,
        @get:com.fasterxml.jackson.annotation.JsonIgnore
        val phoneShared: Boolean = false
    ) {
        companion object {
            fun from(
                booking: ReservationBooking,
                includeManagementDetails: Boolean,
                paymentStatus: PaymentStatus? = null,
                settlement: StayCharge? = null,
                crewLink: SeasonHouseCrew? = null,
                today: LocalDate = LocalDate.now(ReservationBookingService.KST)
            ): ReservationBookingView {
                val crew = booking.bookingCrew
                val rawName = crew.name.trim()
                val shortName = crewLink?.effectiveDisplayLabel()
                    ?: if (rawName.length <= 6) rawName else rawName.take(4)
                return ReservationBookingView(
                    reservationId = booking.id,
                    reservationCode = booking.publicCode,
                    participantAccountId = booking.participantAccount?.id,
                    guestId = booking.guest?.id,
                    requestedByAccountId = booking.requestedByAccount.id,
                    crewId = crew.id,
                    crewName = crew.name,
                    crewShortName = shortName,
                    crewColor = crewLink?.badgeColor?.name ?: "BLUE",
                    status = booking.status,
                    waitlistPosition = booking.waitlistPosition,
                    waitlistReason = booking.waitlistReason,
                    quotaOverridden = booking.quotaOverridden,
                    lateApplication = booking.lateApplication,
                    paymentStatus = if (includeManagementDetails) paymentStatus else null,
                    managerMemo = if (includeManagementDetails) booking.managerMemo else null,
                    teachingRequested = booking.teachingRequested,
                    participantName = booking.guest?.name,
                    stayCompleted = booking.isStayCompleted(today),
                    settlementStatus = if (includeManagementDetails) settlement?.paymentStatus else null,
                    settlementUpdatedAt = if (includeManagementDetails) settlement?.updatedAt?.truncatedTo(java.time.temporal.ChronoUnit.MICROS) else null,
                    settlementAmountKrw = if (includeManagementDetails) settlement?.amountKrw else null,
                    settlementDepositorName = if (includeManagementDetails) settlement?.depositorName else null,
                    settlementNote = if (includeManagementDetails) settlement?.note else null,
                    phoneShared = includeManagementDetails && booking.phoneShared
                )
            }
        }
    }
}

/** Whether one night can be booked right now, and if not, why and (when known) when it opens. */
data class ReservationDayAvailability(
    val date: java.time.LocalDate,
    val bookable: Boolean,
    val opensAt: java.time.LocalDateTime?,
    val unavailableReason: String?,
    val bookingMode: String? = null
)
