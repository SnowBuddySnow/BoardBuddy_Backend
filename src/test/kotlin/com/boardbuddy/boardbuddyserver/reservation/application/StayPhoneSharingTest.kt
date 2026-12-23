package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Privacy policy 5-나: 이번만 동의 lasts until the stay is over and settled; 항상 동의 until withdrawn. */
class StayPhoneSharingTest {
    private fun visible(
        phoneShared: Boolean = true,
        always: Boolean = false,
        stayCompleted: Boolean = false,
        status: StayChargeStatus? = null,
        amountKrw: Int? = null,
        reservation: ReservationStatus = ReservationStatus.CONFIRMED,
        nightPassed: Boolean = stayCompleted,
        activeMember: Boolean = true
    ) = StayPhoneSharing.visible(phoneShared, always, activeMember, reservation, nightPassed, stayCompleted, status, amountKrw)

    @Test
    fun noConsentNeverShowsTheNumber() {
        assertThat(visible(phoneShared = false)).isFalse()
        assertThat(visible(phoneShared = false, stayCompleted = true, status = StayChargeStatus.UNPAID, amountKrw = 20000)).isFalse()
    }

    @Test
    fun onceConsentCoversAStayUntilItIsOverAndSettled() {
        assertThat(visible()).isTrue()
        assertThat(visible(status = StayChargeStatus.PAID, amountKrw = 20000)).isTrue()
        // Over but money still owed: the managers may still need to reach the member.
        assertThat(visible(stayCompleted = true, status = StayChargeStatus.UNPAID, amountKrw = 20000)).isTrue()
        // Over and settled, or nothing to collect: the consent has done its job.
        assertThat(visible(stayCompleted = true, status = StayChargeStatus.PAID, amountKrw = 20000)).isFalse()
        assertThat(visible(stayCompleted = true, status = StayChargeStatus.WAIVED, amountKrw = 20000)).isFalse()
        assertThat(visible(stayCompleted = true, status = StayChargeStatus.REFUNDED, amountKrw = 20000)).isFalse()
        assertThat(visible(stayCompleted = true, status = StayChargeStatus.UNPAID, amountKrw = 0)).isFalse()
        assertThat(visible(stayCompleted = true)).isFalse()
    }

    @Test
    fun alwaysConsentHasNoStayEnd() {
        assertThat(visible(phoneShared = false, always = true, stayCompleted = true, status = StayChargeStatus.PAID, amountKrw = 20000)).isTrue()
    }

    @Test
    fun onceConsentEndsWhenTheStayWillNotHappen() {
        listOf(ReservationStatus.CANCELED, ReservationStatus.REJECTED).forEach {
            assertThat(visible(reservation = it)).isFalse()
        }
        listOf(ReservationStatus.WAITING, ReservationStatus.PENDING_APPROVAL).forEach {
            assertThat(visible(reservation = it)).isTrue()
            assertThat(visible(reservation = it, nightPassed = true)).isFalse()
        }
    }

    @Test
    fun alwaysConsentEndsWhenTheMemberLeavesTheCrew() {
        assertThat(visible(phoneShared = false, always = true, activeMember = false)).isFalse()
        // A stay shared on its own still follows its own rule.
        assertThat(visible(phoneShared = true, always = true, activeMember = false)).isTrue()
    }
}
