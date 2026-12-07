package com.boardbuddy.boardbuddyserver.reservation.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class StayChargeTest {
    @Test fun aStayChargeWithoutAnAmountIsNothingToCollect() {
        val none = StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, amountKrw = 0, paymentStatus = StayChargeStatus.UNPAID)
        val due = StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, amountKrw = 15000, paymentStatus = StayChargeStatus.UNPAID)
        assertThat(none.isBillable()).isFalse()
        assertThat(due.isBillable()).isTrue()
    }
}
