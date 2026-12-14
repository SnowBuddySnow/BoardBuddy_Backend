package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/** Called only while creating an admitted membership, in its existing join transaction. */
@Service
class InitialSeasonPassService(private val passes: SeasonPassRepository, private val clock: Clock) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun assign(membership: CrewMembership, assignedBy: Long) {
        check(membership.status == CrewMembershipStatus.ACTIVE) { "Only admitted memberships receive a pass" }
        val membershipId = checkNotNull(membership.id) { "Save membership before assigning its initial pass" }
        // Explicit allocations, including PAYG, are authoritative. No renewal or backfill here.
        if (passes.findAllByMembershipIdOrderByStartsOnDesc(membershipId).isNotEmpty()) return
        val today = LocalDate.now(clock)
        val year = if (today.monthValue <= SeasonPassService.SEASON_END_MONTH) today.year - 1 else today.year
        passes.save(SeasonPass(membership = membership, name = "풀상주권",
            startsOn = LocalDate.of(year, SeasonPassService.SEASON_START_MONTH, 1),
            endsOn = LocalDate.of(year + 1, SeasonPassService.SEASON_END_MONTH, 31),
            totalNights = null, passType = SeasonPassType.ALLOWANCE, perNightFeeKrw = 0,
            updatedBy = assignedBy, updatedAt = LocalDateTime.now(clock)))
    }
}
