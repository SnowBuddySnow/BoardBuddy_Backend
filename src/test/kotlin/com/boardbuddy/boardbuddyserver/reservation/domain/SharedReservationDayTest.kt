package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseConflictException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SharedReservationDayTest {
    private val house = SeasonHouse(id = 50L, name = "공동 시즌방", dailyCapacity = 4)
    private val first = CoreCrew(id = 10L, name = "첫 크루", crewPin = "1234", crewPinHash = "test", createDefaultSeasonHouse = false)
    private val partner = CoreCrew(id = 20L, name = "다른 크루", crewPin = "1234", crewPinHash = "test", createDefaultSeasonHouse = false)
    private val manager = Account(id = 1L)
    private val now = LocalDateTime.of(2026, 12, 1, 12, 0)
    private val day = ReservationDay(seasonHouse = house, reservationDate = now.toLocalDate())
    private val quotas = mapOf(10L to 2, 20L to 2)
    private var sequence = 100L
    private fun book(crew: CoreCrew = first, guest: ReservationGuest? = null, approval: Boolean = false, guaranteed: Map<Long, Int> = quotas): ReservationBooking {
        val person = Account(id = ++sequence)
        return day.createBooking(crew, manager, if (guest == null) person else null, guest,
            guaranteed, requireManagerApproval = approval).also { it.id = sequence }
    }
    private fun guest(id: Long) = ReservationGuest(id = id, name = "게스트$id", normalizedPhoneNumber = "+821012345678", phoneVerifiedAt = now)

    @Test fun unusedPartnerGuaranteesAreProtectedAndOwnGuaranteesRemainAvailable() {
        book(); book()
        val waiting = book()
        assertThat(waiting.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(waiting.waitlistReason).isEqualTo(WaitlistReason.CREW_QUOTA_FULL)
        assertThat(book(partner).status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(book(partner).status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(book(partner).waitlistReason).isEqualTo(WaitlistReason.HOUSE_FULL)
        assertThat(day.confirmedCountForCrew(10)).isEqualTo(2)
        assertThat(day.waitingCountForCrew(10)).isEqualTo(1)
        assertThat(day.confirmedCount()).isEqualTo(4)
    }
    @Test fun commonPoolIsAvailableAfterGuaranteesAndUnknownCrewsCountTowardUsage() {
        house.dailyCapacity = 5
        repeat(3) { assertThat(book().isConfirmed()).isTrue() }
        assertThat(book().isWaiting()).isTrue()
        assertThat(book(partner).isConfirmed()).isTrue()
        assertThat(book(partner).isConfirmed()).isTrue()
        house.dailyCapacity = 6
        val outsider = CoreCrew(id = 30L, name = "이전 크루", crewPin = "1234", crewPinHash = "test")
        assertThat(book(outsider).isConfirmed()).isTrue()
        assertThat(day.canAutoConfirmForCrew(10, quotas)).isFalse()
    }
    @Test fun unlimitedHouseSkipsCrewQuotaButStillAppliesGuestLimit() {
        house.capacityLimited = false
        house.guestDailyCapacity = 1
        repeat(6) { assertThat(book().isConfirmed()).isTrue() }
        assertThat(book(guest = guest(1)).isConfirmed()).isTrue()
        val waiting = book(guest = guest(2))
        assertThat(waiting.waitlistReason).isEqualTo(WaitlistReason.GUEST_QUOTA_FULL)
        assertThat(day.confirmedGuestCount()).isEqualTo(1)
    }
    @Test fun standaloneHouseWithoutGuaranteesUsesWholeHouseAndNullableGuestLimit() {
        repeat(4) { assertThat(book(guaranteed = emptyMap()).isConfirmed()).isTrue() }
        assertThat(book(guest = guest(1), guaranteed = emptyMap()).waitlistReason).isEqualTo(WaitlistReason.HOUSE_FULL)
        assertThat(day.hasConfirmableGuestCapacity()).isTrue()
    }
    @Test fun duplicateActiveMemberOrGuestIsRejectedButCanceledBookingCanBeRecreated() {
        val booking = book()
        assertThatThrownBy { day.createBooking(first, manager, booking.participantAccount, null) }.isInstanceOf(IllegalStateException::class.java)
        day.cancelBooking(booking.id!!, manager)
        assertThat(day.hasBookingFor(booking.participantAccount!!)).isFalse()
        assertThat(day.createBooking(first, manager, booking.participantAccount, null).isConfirmed()).isTrue()
        val visitor = guest(1)
        book(guest = visitor)
        assertThat(day.hasBookingFor(visitor)).isTrue()
        assertThatThrownBy { book(guest = visitor) }.isInstanceOf(IllegalStateException::class.java)
    }
    @Test fun pendingApprovalUsesCurrentCapacityWhenApprovedAndCanBeRejected() {
        val pending = book(approval = true)
        assertThat(pending.isPendingApproval()).isTrue()
        assertThat(day.confirmedCount()).isZero()
        day.approvePendingBooking(pending.id!!, manager, now, quotas)
        assertThat(pending.isConfirmed()).isTrue()
        book()
        val overQuota = book(approval = true)
        day.approvePendingBooking(overQuota.id!!, manager, now, quotas)
        assertThat(overQuota.waitlistReason).isEqualTo(WaitlistReason.CREW_QUOTA_FULL)
        val rejected = book(guest = guest(3), approval = true)
        day.rejectPendingBooking(rejected.id!!, manager, now)
        assertThat(rejected.status).isEqualTo(ReservationStatus.REJECTED)
        assertThat(day.hasBookingFor(rejected.guest!!)).isFalse()
        assertThatThrownBy { day.approvePendingBooking(rejected.id!!, manager, now, quotas) }.isInstanceOf(IllegalArgumentException::class.java)
    }
    @Test fun guestApprovalCannotBypassGuestQuota() {
        house.guestDailyCapacity = 0
        val pending = book(guest = guest(1), approval = true)
        day.approvePendingBooking(pending.id!!, manager, now, quotas)
        assertThat(pending.waitlistReason).isEqualTo(WaitlistReason.GUEST_QUOTA_FULL)
    }
    @Test fun manualQuotaApprovalRecordsEncroachmentAndRequiresExplicitCapacityOverride() {
        book(); book()
        val waiting = book()
        val approved = day.approveWaitingBooking(waiting.id!!, manager, now, quotas, false)
        assertThat(approved.encroachedOtherCrewQuota).isTrue()
        assertThat(approved.exceededHouseCapacity).isFalse()
        assertThat(approved.booking.quotaOverridden).isTrue()
        book(partner)
        val full = book(partner)
        assertThatThrownBy { day.approveWaitingBooking(full.id!!, manager, now, quotas, false) }
            .isInstanceOf(SeasonHouseConflictException::class.java).hasMessageContaining("정원 초과")
        assertThat(full.isWaiting()).isTrue()
        val overridden = day.approveWaitingBooking(full.id!!, manager, now, quotas, true)
        assertThat(overridden.exceededHouseCapacity).isTrue()
        assertThat(overridden.encroachedOtherCrewQuota).isFalse()
        assertThat(day.confirmedCount()).isEqualTo(5)
        assertThatThrownBy { day.approveWaitingBooking(full.id!!, manager, now, quotas, true) }.isInstanceOf(IllegalArgumentException::class.java)
    }
    @Test fun cancellationPromotesEligibleCrewWithoutConsumingProtectedGuarantees() {
        val occupied = book(partner)
        book(partner)
        val partnerWaiting = book(partner)
        book(); book()
        val firstWaiting = book()
        day.cancelBooking(occupied.id!!, manager, guaranteedByCrew = quotas)
        assertThat(partnerWaiting.isConfirmed()).isTrue()
        assertThat(firstWaiting.isWaiting()).isTrue()
        assertThat(day.nextWaitingBooking()).contains(firstWaiting)
        assertThat(day.findBooking(9999L)).isEmpty()
    }
    @Test fun cancellationSkipsIneligiblePassAndUnauthorizedOrCompletedCancellationIsBlocked() {
        house.dailyCapacity = 1
        val occupied = book(guaranteed = emptyMap())
        val expiredPass = book(guaranteed = emptyMap())
        val eligible = book(guaranteed = emptyMap())
        assertThatThrownBy { day.cancelBooking(occupied.id!!, Account(id = 999L)) }.isInstanceOf(IllegalStateException::class.java)
        occupied.stayCompleted = true
        assertThatThrownBy { day.cancelBooking(occupied.id!!, manager) }.isInstanceOf(IllegalStateException::class.java)
        day.cancelBooking(occupied.id!!, manager, allowManagerOverride = true, eligible = { it.id != expiredPass.id })
        assertThat(expiredPass.isWaiting()).isTrue()
        assertThat(eligible.isConfirmed()).isTrue()
        assertThat(day.waitingCount()).isEqualTo(1)
    }
    @Test fun promotionFillsAvailableCapacitySkipsGuestLimitAndKeepsRemainingWaiters() {
        house.dailyCapacity = 1
        val occupied = book(guaranteed = emptyMap())
        val guestWaiting = book(guest = guest(1), guaranteed = emptyMap())
        val memberWaiting = book(guaranteed = emptyMap())
        house.dailyCapacity = 3
        house.guestDailyCapacity = 0
        assertThat(day.promoteAvailable(emptyMap()) { true }).containsExactly(memberWaiting)
        assertThat(guestWaiting.isWaiting()).isTrue()
        house.guestDailyCapacity = null
        assertThat(day.promoteAvailable(emptyMap()) { true }).containsExactly(guestWaiting)
        assertThat(day.promoteAvailable(emptyMap()) { true }).isEmpty()
        day.cancelBooking(occupied.id!!, occupied.participantAccount!!, guaranteedByCrew = emptyMap())
        assertThat(day.nextWaitingBooking()).isEmpty()
    }
    @Test fun guestQuotaRequiresExplicitOverrideEvenForAnUnlimitedHouse() {
        house.capacityLimited = false
        house.guestDailyCapacity = 0
        val waiting = book(guest = guest(1))
        assertThat(waiting.waitlistReason).isEqualTo(WaitlistReason.GUEST_QUOTA_FULL)
        assertThatThrownBy { day.approveWaitingBooking(waiting.id!!, manager, now, quotas, false) }
            .isInstanceOf(SeasonHouseConflictException::class.java)
        val result = day.approveWaitingBooking(waiting.id!!, manager, now, quotas, true)
        assertThat(result.exceededGuestCapacity).isTrue()
        assertThat(result.exceededHouseCapacity).isFalse()
        assertThat(result.booking.isConfirmed()).isTrue()
    }

    @Test fun confirmedStaysCompleteOnceTheirNightHasPassed() {
        house.dailyCapacity = 1
        val confirmed = book(guaranteed = emptyMap())
        val waiting = book(guaranteed = emptyMap())
        val stayDate = day.reservationDate
        assertThat(confirmed.isStayCompleted(stayDate)).isFalse()
        assertThat(confirmed.isStayCompleted(stayDate.plusDays(1))).isTrue()
        assertThat(waiting.isStayCompleted(stayDate.plusDays(1))).isFalse()
    }
}
