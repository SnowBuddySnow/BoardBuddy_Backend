package com.boardbuddy.boardbuddyserver.reservation.application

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
        amountKrw: Int? = null
    ) = StayPhoneSharing.visible(phoneShared, always, stayCompleted, status, amountKrw)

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
}
