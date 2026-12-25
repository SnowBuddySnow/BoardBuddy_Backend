package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import java.time.Clock
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class CrewDiscoveryTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var crewRepository: CoreCrewRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var applicationRepository: MembershipApplicationRepository
    @Mock lateinit var bookingRepository: ReservationBookingRepository
    @Mock lateinit var seasonHouseCrewRepository: com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
    @Mock lateinit var clock: Clock
    @Mock lateinit var events: org.springframework.context.ApplicationEventPublisher
    @Mock lateinit var initialPasses: com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
    @Mock lateinit var phoneSharing: com.boardbuddy.boardbuddyserver.account.application.PhoneSharingConsentService
    @InjectMocks lateinit var service: CrewService

    @Test
    fun listsApprovedActiveCrewsAndSupportsSchoolSearch() {
        val account = Account(id = 7L)
        val school = School(id = 3L, name = "한국대학교")
        val crew = CoreCrew(
            id = 11L,
            name = "Board Riders",
            affiliatedSchool = school,
            status = CrewStatus.ACTIVE,
            approvalStatus = CrewApprovalStatus.APPROVED,
            dailyCapacity = 8,
            capacityLimited = true,
            reservationPeriodLimitDays = 7,
            crewPin = "1234",
            crewPinHash = "hash"
        )

        `when`(accountRepository.findById(account.id!!)).thenReturn(Optional.of(account))
        `when`(
            crewRepository.findAllByStatusAndApprovalStatusOrderByNameAsc(
                CrewStatus.ACTIVE,
                CrewApprovalStatus.APPROVED
            )
        ).thenReturn(listOf(crew))
        `when`(
            membershipRepository.countByCrewAndStatus(
                crew,
                CrewMembershipStatus.ACTIVE
            )
        ).thenReturn(4L)

        val result = service.discoverCrews(account.id!!, "한국대")
        val view = result.single()
        assertThat(view.crewId).isEqualTo(11L)
        assertThat(view.crewName).isEqualTo("Board Riders")
        assertThat(view.schoolName).isEqualTo("한국대학교")
        assertThat(view.memberCount).isEqualTo(4L)
    }

    @Test
    fun excludesCrewsThatDoNotMatchTheQuery() {
        val account = Account(id = 7L)
        val crew = CoreCrew(
            id = 11L,
            name = "Board Riders",
            status = CrewStatus.ACTIVE,
            approvalStatus = CrewApprovalStatus.APPROVED,
            dailyCapacity = 8,
            capacityLimited = true,
            reservationPeriodLimitDays = 7,
            crewPin = "1234",
            crewPinHash = "hash"
        )

        `when`(accountRepository.findById(account.id!!)).thenReturn(Optional.of(account))
        `when`(
            crewRepository.findAllByStatusAndApprovalStatusOrderByNameAsc(
                CrewStatus.ACTIVE,
                CrewApprovalStatus.APPROVED
            )
        ).thenReturn(listOf(crew))

        assertThat(service.discoverCrews(account.id!!, "unrelated")).isEmpty()
    }
}
