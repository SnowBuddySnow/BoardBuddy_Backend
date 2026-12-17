package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.api.Test
import org.mockito.kotlin.*
import java.time.*

class InitialSeasonPassServiceTest {
    private val passes = mock<SeasonPassRepository>()
    private val crew = CoreCrew(id = 1L, name = "Fixture", dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "1234", crewPinHash = "fixture")
    private val membership = CrewMembership(id = 2L, account = Account(id = 3L), crew = crew,
        role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.of(2026, 12, 13, 2, 0))
    private fun service(date: String) = InitialSeasonPassService(passes, Clock.fixed(Instant.parse(date + "T00:00:00Z"), ZoneId.of("Asia/Seoul")))

    @ParameterizedTest @CsvSource("2026-01-01,2025-10-01,2026-03-31", "2026-03-31,2025-10-01,2026-03-31", "2026-04-01,2026-10-01,2027-03-31", "2026-10-01,2026-10-01,2027-03-31", "2026-12-13,2026-10-01,2027-03-31")
    fun usesExistingSeasonBoundaries(date: String, start: String, end: String) {
        service(date).assign(membership, 99L)
        argumentCaptor<SeasonPass>().apply {
            verify(passes).save(capture())
            assertThat(firstValue.startsOn).isEqualTo(LocalDate.parse(start))
            assertThat(firstValue.endsOn).isEqualTo(LocalDate.parse(end))
            assertThat(firstValue.name).isEqualTo("풀상주권")
            assertThat(firstValue.passType).isEqualTo(SeasonPassType.ALLOWANCE)
            assertThat(firstValue.totalNights).isNull()
            assertThat(firstValue.perNightFeeKrw).isZero()
            assertThat(firstValue.updatedBy).isEqualTo(99L)
        }
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.EnumSource(SeasonPassType::class)
    fun preservesEveryExistingAllocation(type: SeasonPassType) {
        val existing = SeasonPass(id = 9L, membership = membership, name = "Custom", passType = type,
            startsOn = LocalDate.of(2026,10,1), endsOn = LocalDate.of(2027,3,31),
            totalNights = if (type == SeasonPassType.PAYG) null else 5, updatedBy = 1L, updatedAt = LocalDateTime.now())
        whenever(passes.findAllByMembershipIdOrderByStartsOnDesc(2L)).thenReturn(listOf(existing))
        service("2026-12-13").assign(membership, 99L)
        verify(passes, never()).save(any<SeasonPass>())
        assertThat(existing.name).isEqualTo("Custom")
        assertThat(existing.updatedBy).isEqualTo(1L)
    }
}
