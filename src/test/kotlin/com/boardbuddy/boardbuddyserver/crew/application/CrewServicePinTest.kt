package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class CrewServicePinTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var crewRepository: CoreCrewRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var applicationRepository: MembershipApplicationRepository
    @Mock lateinit var bookingRepository: ReservationBookingRepository
    @Mock lateinit var seasonHouseCrewRepository: SeasonHouseCrewRepository
    @Mock lateinit var clock: Clock
    @Mock lateinit var events: org.springframework.context.ApplicationEventPublisher
    @Mock lateinit var initialPasses: com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
    @Mock lateinit var phoneSharing: com.boardbuddy.boardbuddyserver.account.application.PhoneSharingConsentService
    @InjectMocks lateinit var service: CrewService

    @Test
    fun captainCanViewCurrentPin() {
        val fixture = prepare(CrewRole.CREW_CAPTAIN)
        prepareView(fixture)

        val view = service.getCrew(fixture.account.id!!, fixture.crew.id!!)

        assertThat(view.crewPin).isEqualTo("1234")
    }

    @Test
    fun managerCannotViewCurrentPin() {
        val fixture = prepare(CrewRole.CREW_MANAGER)
        prepareView(fixture)

        val view = service.getCrew(fixture.account.id!!, fixture.crew.id!!)

        assertThat(view.crewPin).isNull()
    }

    @Test
    fun captainCanResetPinToValidServerGeneratedValue() {
        val fixture = prepare(CrewRole.CREW_CAPTAIN)

        val pin = service.resetPin(fixture.account.id!!, fixture.crew.id!!)

        assertThat(pin).matches("\\d{4}")
        assertThat(fixture.crew.crewPin).isEqualTo(pin)
        assertThat(BCryptPasswordEncoder().matches(pin, fixture.crew.crewPinHash)).isTrue()
    }

    @Test
    fun managerCannotResetPin() {
        val fixture = prepare(CrewRole.CREW_MANAGER)

        assertThatThrownBy { service.resetPin(fixture.account.id!!, fixture.crew.id!!) }
            .isInstanceOf(ForbiddenException::class.java)
            .hasMessageContaining("captain")
    }

    @Test
    fun memberCanLeaveCrew() {
        val fixture = prepareLeaving(CrewRole.CREW_MEMBER)
        val leftAt = Instant.parse("2026-08-28T03:00:00Z")
        `when`(clock.instant()).thenReturn(leftAt)
        `when`(clock.zone).thenReturn(ZoneOffset.UTC)

        service.leaveCrew(fixture.account.id!!, fixture.crew.id!!)

        assertThat(fixture.membership.status).isEqualTo(CrewMembershipStatus.LEFT)
        assertThat(fixture.membership.managerAccess).isFalse()
        assertThat(fixture.membership.leftAt).isEqualTo(LocalDateTime.ofInstant(leftAt, ZoneOffset.UTC))
    }

    @Test
    fun captainMustTransferCaptaincyBeforeLeavingCrew() {
        val fixture = prepareLeaving(CrewRole.CREW_CAPTAIN)

        assertThatThrownBy { service.leaveCrew(fixture.account.id!!, fixture.crew.id!!) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("transfer captaincy")

        assertThat(fixture.membership.status).isEqualTo(CrewMembershipStatus.ACTIVE)
        assertThat(fixture.membership.leftAt).isNull()
    }

    private fun prepareLeaving(role: CrewRole): Fixture {
        val account = Account(id = 7L)
        val crew = CoreCrew(id = 11L, name = "Test Crew", status = CrewStatus.ACTIVE, crewPin = "1234", crewPinHash = "h")
        val membership = CrewMembership(account = account, crew = crew, role = role, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now())
        `when`(accountRepository.findForCrewJoin(7L)).thenReturn(Optional.of(account))
        `when`(membershipRepository.lockActiveMember(11L, 7L)).thenReturn(Optional.of(membership))
        return Fixture(account, crew, membership)
    }

    private fun prepare(role: CrewRole): Fixture {
        val account = Account(id = 7L)
        val crew = CoreCrew(
            id = 11L,
            name = "Test Crew",
            status = CrewStatus.ACTIVE,
            dailyCapacity = 1,
            capacityLimited = false,
            reservationPeriodLimitDays = 0,
            crewPin = "1234",
            crewPinHash = BCryptPasswordEncoder().encode("1234")!!
        )
        val membership = CrewMembership(
            account = account,
            crew = crew,
            role = role,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.now()
        )

        `when`(accountRepository.findById(account.id!!)).thenReturn(Optional.of(account))
        `when`(crewRepository.findById(crew.id!!)).thenReturn(Optional.of(crew))
        `when`(
            membershipRepository.findByAccountAndCrewAndStatus(
                account,
                crew,
                CrewMembershipStatus.ACTIVE
            )
        ).thenReturn(Optional.of(membership))
        return Fixture(account, crew, membership)
    }

    private fun prepareView(fixture: Fixture) {
        `when`(
            membershipRepository.findAllByCrewAndStatus(
                fixture.crew,
                CrewMembershipStatus.ACTIVE
            )
        ).thenReturn(listOf(fixture.membership))
        if (fixture.membership.role == CrewRole.CREW_CAPTAIN) {
            `when`(profileRepository.findByAccount(fixture.account)).thenReturn(Optional.empty())
        }
    }

    private data class Fixture(val account: Account, val crew: CoreCrew, val membership: CrewMembership)
}
