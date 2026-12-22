package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus

/**
 * When a member's phone number may be shown for one stay, as the privacy policy (5-나) promises:
 * - 이번만 동의 covers that stay until it is over and settled. While money is still owed for a past
 *   stay the managers may still need to reach the member, so the number stays until it is paid.
 *   A stay that will not happen (canceled, rejected, or never confirmed before its night) ends it too.
 * - 항상 동의 is a standing choice with no stay end; it lasts until the member withdraws it or leaves
 *   the crew.
 */
internal object StayPhoneSharing {
    fun visible(
        phoneShared: Boolean,
        always: Boolean,
        activeMember: Boolean,
        status: ReservationStatus,
        nightPassed: Boolean,
        stayCompleted: Boolean,
        settlementStatus: StayChargeStatus?,
        settlementAmountKrw: Int?
    ): Boolean {
        if (always && activeMember) return true
        if (!phoneShared) return false
        if (status == ReservationStatus.CANCELED || status == ReservationStatus.REJECTED) return false
        if (stayCompleted) return settlementStatus == StayChargeStatus.UNPAID && (settlementAmountKrw ?: 0) > 0
        return !nightPassed
    }
}
