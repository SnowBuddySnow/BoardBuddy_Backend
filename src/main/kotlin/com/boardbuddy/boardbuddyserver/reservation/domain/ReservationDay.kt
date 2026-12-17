package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseConflictException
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
import java.util.LinkedHashSet
import java.util.Optional

@Entity
@Table(
    name = "reservation_days",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_reservation_days_house_date",
            columnNames = ["season_house_id", "reservation_date"]
        )
    ]
)
class ReservationDay(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "season_house_id", nullable = false)
    var seasonHouse: SeasonHouse,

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

    fun confirmedCount(): Long {
        return this.bookings.count { it.isConfirmed() }.toLong()
    }

    fun confirmedCountForCrew(crewId: Long): Int {
        return this.bookings.count { it.isConfirmed() && it.bookingCrew.id == crewId }
    }

    fun waitingCountForCrew(crewId: Long): Int {
        return this.bookings.count { it.isWaiting() && it.bookingCrew.id == crewId }
    }

    fun confirmedGuestCount(): Long {
        return this.bookings.count { it.isConfirmed() && it.guest != null }.toLong()
    }

    fun waitingCount(): Long {
        return this.bookings.count { it.isWaiting() }.toLong()
    }

    fun hasConfirmableHouseCapacity(): Boolean {
        return !this.seasonHouse.capacityLimited || confirmedCount() < this.seasonHouse.dailyCapacity
    }

    fun hasConfirmableGuestCapacity(): Boolean {
        val cap = this.seasonHouse.guestDailyCapacity ?: return true
        return confirmedGuestCount() < cap
    }

    /** Post-deadline seats are house-wide: crew guarantees do not apply, guest capacity does. */
    fun hasLateApplicationSeat(isGuest: Boolean): Boolean =
        hasConfirmableHouseCapacity() && (!isGuest || hasConfirmableGuestCapacity())

    fun canAutoConfirmForCrew(crewId: Long, guaranteedByCrew: Map<Long, Int>): Boolean {
        if (!this.seasonHouse.capacityLimited) return true
        val totalConfirmed = confirmedCount().toInt()
        if (totalConfirmed >= this.seasonHouse.dailyCapacity) return false
        if (guaranteedByCrew.isEmpty()) return true

        val crewConfirmed = confirmedCountForCrew(crewId)
        val crewGuaranteed = guaranteedByCrew[crewId] ?: 0
        if (crewConfirmed < crewGuaranteed) return true

        val allCrewIds = LinkedHashSet<Long>().apply {
            addAll(guaranteedByCrew.keys)
            bookings.filter { it.isConfirmed() }.mapNotNullTo(this) { it.bookingCrew.id }
        }
        val reservedAndUsed = allCrewIds.sumOf { cid ->
            maxOf(confirmedCountForCrew(cid), guaranteedByCrew[cid] ?: 0)
        }
        return reservedAndUsed < this.seasonHouse.dailyCapacity
    }

    fun waitlistReasonFor(crewId: Long, isGuest: Boolean, guaranteedByCrew: Map<Long, Int>): WaitlistReason {
        if (this.seasonHouse.capacityLimited && confirmedCount() >= this.seasonHouse.dailyCapacity) {
            return WaitlistReason.HOUSE_FULL
        }
        if (isGuest && !hasConfirmableGuestCapacity()) {
            return WaitlistReason.GUEST_QUOTA_FULL
        }
        return WaitlistReason.CREW_QUOTA_FULL
    }

    fun createBooking(
        bookingCrew: CoreCrew,
        requester: Account,
        participant: Account?,
        guest: ReservationGuest?,
        guaranteedByCrew: Map<Long, Int> = emptyMap(),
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
            bookingCrew = bookingCrew,
            participantAccount = participant,
            guest = guest,
            requestedByAccount = requester,
            guestInvitation = guestInvitation,
            memberSeasonPass = memberSeasonPass,
            status = ReservationStatus.WAITING,
            teachingRequested = false
        )

        val now = LocalDateTime.now()
        val crewId = bookingCrew.id ?: -1L
        if (requireManagerApproval) {
            booking.markPendingApproval()
        } else if (guest != null) {
            if (canAutoConfirmForCrew(crewId, guaranteedByCrew) && hasConfirmableGuestCapacity()) {
                booking.markConfirmed(now)
            } else {
                booking.markWaiting(
                    nextWaitlistPosition(),
                    now,
                    waitlistReasonFor(crewId, isGuest = true, guaranteedByCrew = guaranteedByCrew)
                )
            }
        } else if (canAutoConfirmForCrew(crewId, guaranteedByCrew)) {
            booking.markConfirmed(now)
        } else {
            booking.markWaiting(
                nextWaitlistPosition(),
                now,
                waitlistReasonFor(crewId, isGuest = false, guaranteedByCrew = guaranteedByCrew)
            )
        }

        this.bookings.add(booking)
        this.touchForOptimisticLock()
        return booking
    }

    fun approvePendingBooking(
        reservationId: Long,
        approver: Account,
        now: LocalDateTime,
        guaranteedByCrew: Map<Long, Int> = emptyMap()
    ): ReservationBooking {
        val booking = findActiveBooking(reservationId)
        booking.approve(approver, now)
        val crewId = booking.bookingCrew.id ?: -1L
        val canConfirmGuest = booking.guest == null || hasConfirmableGuestCapacity()
        if (canAutoConfirmForCrew(crewId, guaranteedByCrew) && canConfirmGuest) {
            booking.markConfirmed(now)
        } else {
            booking.markWaiting(
                nextWaitlistPosition(),
                now,
                waitlistReasonFor(crewId, isGuest = booking.guest != null, guaranteedByCrew = guaranteedByCrew)
            )
        }
        this.touchForOptimisticLock()
        return booking
    }

    data class WaitlistApprovalOutcome(
        val booking: ReservationBooking,
        val exceededHouseCapacity: Boolean,
        val encroachedOtherCrewQuota: Boolean,
        val exceededGuestCapacity: Boolean = false
    )

    fun approveWaitingBooking(
        reservationId: Long,
        approver: Account,
        now: LocalDateTime,
        guaranteedByCrew: Map<Long, Int>,
        allowCapacityOverride: Boolean
    ): WaitlistApprovalOutcome {
        val booking = findActiveBooking(reservationId)
        require(booking.isWaiting()) { "대기 상태의 예약만 직접 승인할 수 있습니다." }

        val currentConfirmed = confirmedCount().toInt()
        val wouldExceedCapacity = this.seasonHouse.capacityLimited && currentConfirmed >= this.seasonHouse.dailyCapacity
        val wouldExceedGuestCapacity = booking.guest != null && !hasConfirmableGuestCapacity()
        if ((wouldExceedCapacity || wouldExceedGuestCapacity) && !allowCapacityOverride) {
            throw SeasonHouseConflictException(
                message = if (wouldExceedGuestCapacity) "게스트 정원(${this.seasonHouse.guestDailyCapacity}명)이 가득 차 있습니다. 정원 초과 승인을 확인해 주세요."
                    else "방 총 정원(${this.seasonHouse.dailyCapacity}명)이 가득 차 있습니다. 정원 초과 승인을 확인한 뒤 다시 시도해 주세요.",
                code = "CAPACITY_OVERRIDE_REQUIRED",
                details = mapOf(
                    "guestDailyCapacity" to this.seasonHouse.guestDailyCapacity,
                    "confirmedGuestCount" to confirmedGuestCount(),
                    "dailyCapacity" to this.seasonHouse.dailyCapacity,
                    "confirmedCount" to currentConfirmed,
                    "projectedConfirmedCount" to (currentConfirmed + 1)
                )
            )
        }

        val targetCrewId = booking.bookingCrew.id ?: -1L
        val encroachedOtherCrew = !wouldExceedCapacity && !canAutoConfirmForCrew(targetCrewId, guaranteedByCrew)

        booking.approveFromWaitlist(approver, now)
        this.touchForOptimisticLock()
        return WaitlistApprovalOutcome(
            booking = booking,
            exceededHouseCapacity = wouldExceedCapacity,
            encroachedOtherCrewQuota = encroachedOtherCrew,
            exceededGuestCapacity = wouldExceedGuestCapacity
        )
    }

    /**
     * Approves a late application under review. It never held a seat, so a full house needs an
     * explicit override instead of silently joining the waitlist after the deadline.
     */
    fun approveLatePendingBooking(
        reservationId: Long,
        approver: Account,
        now: LocalDateTime,
        allowCapacityOverride: Boolean
    ): WaitlistApprovalOutcome {
        val booking = findActiveBooking(reservationId)
        require(booking.lateApplication && booking.isPendingApproval()) { "마감 후 승인 대기 신청만 승인할 수 있습니다." }
        val currentConfirmed = confirmedCount().toInt()
        val exceedsHouse = !hasConfirmableHouseCapacity()
        val exceedsGuest = booking.guest != null && !hasConfirmableGuestCapacity()
        if ((exceedsHouse || exceedsGuest) && !allowCapacityOverride) {
            throw SeasonHouseConflictException(
                message = if (exceedsGuest) "게스트 정원(${this.seasonHouse.guestDailyCapacity}명)이 가득 차 있습니다. 정원 초과 승인을 확인해 주세요."
                    else "방 총 정원(${this.seasonHouse.dailyCapacity}명)이 가득 차 있습니다. 정원 초과 승인을 확인한 뒤 다시 시도해 주세요.",
                code = "CAPACITY_OVERRIDE_REQUIRED",
                details = mapOf(
                    "guestDailyCapacity" to this.seasonHouse.guestDailyCapacity,
                    "confirmedGuestCount" to confirmedGuestCount(),
                    "dailyCapacity" to this.seasonHouse.dailyCapacity,
                    "confirmedCount" to currentConfirmed,
                    "projectedConfirmedCount" to (currentConfirmed + 1)
                )
            )
        }
        booking.approve(approver, now)
        booking.markConfirmed(now)
        if (exceedsHouse || exceedsGuest) booking.quotaOverridden = true
        this.touchForOptimisticLock()
        return WaitlistApprovalOutcome(booking, exceedsHouse, encroachedOtherCrewQuota = false, exceededGuestCapacity = exceedsGuest)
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
        guaranteedByCrew: Map<Long, Int> = emptyMap(),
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
            promoteNextWaiting(guaranteedByCrew, eligible)
        }
        this.touchForOptimisticLock()
        return booking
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

    private fun nextWaitlistPosition(): Int {
        return (this.bookings.filter { it.isWaiting() }
            .mapNotNull { it.waitlistPosition }
            .maxOrNull() ?: 0) + 1
    }

    fun promoteAvailable(
        guaranteedByCrew: Map<Long, Int> = emptyMap(),
        eligible: (ReservationBooking) -> Boolean
    ): List<ReservationBooking> {
        val promoted = ArrayList<ReservationBooking>()
        while (hasConfirmableHouseCapacity()) {
            val next = bookings.filter { it.isWaiting() }.sortedWith(
                compareBy<ReservationBooking> { it.waitlistPosition ?: Int.MAX_VALUE }.thenBy { it.id }
            ).firstOrNull { candidate ->
                val crewId = candidate.bookingCrew.id ?: -1L
                canAutoConfirmForCrew(crewId, guaranteedByCrew) &&
                    (candidate.guest == null || hasConfirmableGuestCapacity()) &&
                    eligible(candidate)
            } ?: break
            next.promote(LocalDateTime.now())
            promoted.add(next)
        }
        if (promoted.isNotEmpty()) touchForOptimisticLock()
        return promoted
    }

    private fun promoteNextWaiting(
        guaranteedByCrew: Map<Long, Int>,
        eligible: (ReservationBooking) -> Boolean
    ) {
        if (!hasConfirmableHouseCapacity()) {
            return
        }
        this.bookings.filter { it.isWaiting() }.sortedWith(
            compareBy<ReservationBooking> { it.waitlistPosition ?: Int.MAX_VALUE }.thenBy { it.id }
        ).firstOrNull { candidate ->
            val crewId = candidate.bookingCrew.id ?: -1L
            canAutoConfirmForCrew(crewId, guaranteedByCrew) &&
                (candidate.guest == null || hasConfirmableGuestCapacity()) &&
                eligible(candidate)
        }?.promote(LocalDateTime.now())
    }
}
