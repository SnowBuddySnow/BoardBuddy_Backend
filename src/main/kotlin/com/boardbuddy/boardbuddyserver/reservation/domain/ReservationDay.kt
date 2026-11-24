package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import jakarta.persistence.Version
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.ArrayList
import java.util.Optional

@Entity
@Table(
    name = "reservation_days",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_reservation_days_crew_date",
            columnNames = ["crew_id", "reservation_date"]
        )
    ]
)
class ReservationDay(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    var crew: CoreCrew,

    @Column(name = "reservation_date", nullable = false)
    var reservationDate: LocalDate,

    @OneToMany(mappedBy = "reservationDay", cascade = [CascadeType.ALL], orphanRemoval = true)
    var bookings: MutableList<ReservationBooking> = ArrayList(),

    @Version
    @Column(nullable = false)
    var version: Long? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) {

    fun touchForOptimisticLock() {
        this.updatedAt = LocalDateTime.now()
    }

    fun hasBookingFor(participant: Account): Boolean {
        return this.bookings.any { b ->
            b.participantAccount != null &&
                b.participantAccount!!.id == participant.id &&
                b.isActive()
        }
    }

    fun hasBookingFor(guest: ReservationGuest): Boolean {
        return this.bookings.any { b ->
            b.guest != null &&
                b.guest!!.id == guest.id &&
                b.isActive()
        }
    }

    fun createBooking(
        requester: Account,
        participant: Account?,
        guest: ReservationGuest?,
        requireManagerApproval: Boolean = false,
        guestInvitation: GuestInvitation? = null,
        memberSeasonPass: SeasonPass? = null
    ): ReservationBooking {
        if (participant != null && this.hasBookingFor(participant)) {
            throw IllegalStateException("Account already has a reservation for this day")
        }
        if (guest != null && this.hasBookingFor(guest)) {
            throw IllegalStateException("Guest already has a reservation for this day")
        }

        val booking = ReservationBooking(
            reservationDay = this,
            participantAccount = participant,
            guest = guest,
            requestedByAccount = requester,
            guestInvitation = guestInvitation,
            memberSeasonPass = memberSeasonPass,
            status = ReservationStatus.WAITING,
            teachingRequested = false
        )

        val now = LocalDateTime.now()
        if (requireManagerApproval) {
            booking.markPendingApproval()
        } else if (guest != null) {
            if (hasConfirmableCapacity() && hasConfirmableGuestCapacity()) {
                booking.markConfirmed(now)
            } else {
                booking.markWaiting(nextWaitlistPosition(), now)
            }
        } else if (hasConfirmableCapacity()) {
            booking.markConfirmed(now)
        } else {
            booking.markWaiting(nextWaitlistPosition(), now)
        }

        this.bookings.add(booking)
        this.touchForOptimisticLock()
        return booking
    }

    fun approvePendingBooking(reservationId: Long, approver: Account, now: LocalDateTime): ReservationBooking {
        val booking = findActiveBooking(reservationId)
        booking.approve(approver, now)
        val canConfirmGuest = booking.guest == null || hasConfirmableGuestCapacity()
        if (hasConfirmableCapacity() && canConfirmGuest) {
            booking.markConfirmed(now)
        } else {
            booking.markWaiting(nextWaitlistPosition(), now)
        }
        this.touchForOptimisticLock()
        return booking
    }

    fun rejectPendingBooking(reservationId: Long, approver: Account, now: LocalDateTime): ReservationBooking {
        val booking = findActiveBooking(reservationId)
        booking.reject(approver, now)
        this.touchForOptimisticLock()
        return booking
    }

    fun cancelBooking(
        reservationId: Long,
        requester: Account,
        allowManagerOverride: Boolean = false,
        eligible: (ReservationBooking) -> Boolean = { true }
    ): ReservationBooking {
        val booking = findActiveBooking(reservationId)
        if (!allowManagerOverride &&
            booking.requestedByAccount.id != requester.id &&
            (booking.participantAccount == null || booking.participantAccount!!.id != requester.id)
        ) {
            throw IllegalStateException("Only the requester or participant can cancel this reservation")
        }

        if (!allowManagerOverride) {
            check(!booking.stayCompleted) { "이용 완료된 숙박 예약은 취소할 수 없습니다." }
        }
        val wasConfirmed = booking.isConfirmed()
        booking.cancel(LocalDateTime.now())
        if (wasConfirmed) {
            promoteNextWaiting(eligible)
        }
        this.touchForOptimisticLock()
        return booking
    }

    fun confirmedCount(): Long {
        return this.bookings.count { it.isConfirmed() }.toLong()
    }

    fun confirmedGuestCount(): Long {
        return this.bookings.count { it.isConfirmed() && it.guest != null }.toLong()
    }

    fun waitingCount(): Long {
        return this.bookings.count { it.isWaiting() }.toLong()
    }

    fun nextWaitingBooking(): Optional<ReservationBooking> {
        val next = this.bookings.filter { it.isWaiting() }
            .minWithOrNull(
                compareBy<ReservationBooking, Int?>(nullsLast()) { it.waitlistPosition }
                    .thenBy(nullsLast()) { it.createdAt }
                    .thenBy(nullsLast()) { it.id }
            )
        return Optional.ofNullable(next)
    }

    fun findBooking(reservationId: Long): Optional<ReservationBooking> {
        return Optional.ofNullable(this.bookings.firstOrNull { it.id == reservationId })
    }

    private fun findActiveBooking(reservationId: Long): ReservationBooking {
        return this.bookings.firstOrNull { it.id == reservationId && it.isActive() }
            ?: throw IllegalArgumentException("Active reservation not found: $reservationId")
    }

    private fun hasConfirmableCapacity(): Boolean {
        return !this.crew.capacityLimited || confirmedCount() < this.crew.dailyCapacity
    }

    private fun hasConfirmableGuestCapacity(): Boolean {
        val cap = this.crew.requirePolicy().guestDailyCapacity ?: return true
        return confirmedGuestCount() < cap
    }

    private fun nextWaitlistPosition(): Int {
        return (this.bookings.filter { it.isWaiting() }
            .mapNotNull { it.waitlistPosition }
            .maxOrNull() ?: 0) + 1
    }

    fun promoteAvailable(eligible: (ReservationBooking) -> Boolean): List<ReservationBooking> {
        val promoted = ArrayList<ReservationBooking>()
        while (hasConfirmableCapacity()) {
            val next = bookings.filter { it.isWaiting() }.sortedWith(
                compareBy<ReservationBooking> { it.waitlistPosition ?: Int.MAX_VALUE }.thenBy { it.id }
            ).firstOrNull { candidate ->
                (candidate.guest == null || hasConfirmableGuestCapacity()) && eligible(candidate)
            } ?: break
            next.promote(LocalDateTime.now())
            promoted.add(next)
        }
        if (promoted.isNotEmpty()) touchForOptimisticLock()
        return promoted
    }

    private fun promoteNextWaiting(eligible: (ReservationBooking) -> Boolean) {
        if (!hasConfirmableCapacity()) {
            return
        }
        this.bookings.filter { it.isWaiting() }.sortedWith(
            compareBy<ReservationBooking> { it.waitlistPosition ?: Int.MAX_VALUE }.thenBy { it.id }
        ).firstOrNull { candidate ->
            (candidate.guest == null || hasConfirmableGuestCapacity()) && eligible(candidate)
        }?.promote(LocalDateTime.now())
    }
}
