package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMemberManagerNote
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.ManagerNoteCategory
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMemberManagerNoteRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassPlanRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class SeasonHouseMatrixServiceTest {

    @Mock lateinit var access: SeasonPassService
    @Mock lateinit var seasonHouseService: SeasonHouseService
    @Mock lateinit var crewRepository: CoreCrewRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var dayRepository: ReservationDayRepository
    @Mock lateinit var bookingRepository: ReservationBookingRepository
    @Mock lateinit var passPlanRepository: SeasonPassPlanRepository
    @Mock lateinit var passRepository: SeasonPassRepository
    @Mock lateinit var chargeRepository: StayChargeRepository
    @Mock lateinit var noteRepository: CrewMemberManagerNoteRepository
    @Mock lateinit var eventRepository: EventRepository
    @Mock lateinit var history: MemoHistory
    @Mock lateinit var auditRepository: ManagerActionLogRepository

    // 2026-12-12 05:00 KST (after default 04:00 KST same-day cutoff!)
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-11T20:00:00Z"), ZoneOffset.UTC)
    private lateinit var service: SeasonHouseMatrixService

    @BeforeEach
    fun setUp() {
        service = SeasonHouseMatrixService(
            access, seasonHouseService, crewRepository, membershipRepository, profileRepository, accountRepository,
            dayRepository, bookingRepository, passPlanRepository, passRepository, chargeRepository,
            noteRepository, eventRepository, history, auditRepository, fixedClock
        )
    }

    @Test
    fun getMatrixSortsKoreanAlphabeticallyCombinesDualLayerChargesPrivateNotesGuestsAndEvents() {
        val crew = CoreCrew(id = 10L, name = "Alpine", status = CrewStatus.ACTIVE, dailyCapacity = 12, crewPin = "1234", crewPinHash = "h")
        val link = crew.requireActiveSeasonHouseLink().also { it.id = 1000L; it.seasonHouse.id = 2000L }
        val house = link.seasonHouse
        val manager = Account(id = 1L, status = AccountStatus.ACTIVE)
        val memberA = Account(id = 2L, status = AccountStatus.ACTIVE)
        val memberB = Account(id = 3L, status = AccountStatus.ACTIVE)
        val mA = CrewMembership(id = 20L, account = memberA, crew = crew, role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.of(2026, 10, 1, 0, 0))
        val mB = CrewMembership(id = 21L, account = memberB, crew = crew, role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.of(2026, 10, 1, 0, 0))

        val day12 = ReservationDay(id = 100L, seasonHouse = house, reservationDate = LocalDate.of(2026, 12, 12))
        val day13 = ReservationDay(id = 101L, seasonHouse = house, reservationDate = LocalDate.of(2026, 12, 13))
        val passA = SeasonPass(id = 300L, membership = mA, name = "예약금형 10박권", startsOn = LocalDate.of(2026, 11, 1), endsOn = LocalDate.of(2027, 4, 30), totalNights = 10, perNightFeeKrw = 10000, updatedBy = 1L, updatedAt = LocalDateTime.of(2026, 11, 1, 0, 0))
        val guest = ReservationGuest(id = 500L, name = "강게스트", normalizedPhoneNumber = "+821012345678", phoneVerifiedAt = LocalDateTime.of(2026, 12, 10, 12, 0))

        val bMember = ReservationBooking(id = 400L, reservationDay = day12, bookingCrew = crew, participantAccount = memberA, requestedByAccount = memberA, memberSeasonPass = passA, status = ReservationStatus.CONFIRMED)
        val bGuest = ReservationBooking(id = 401L, reservationDay = day13, bookingCrew = crew, guest = guest, requestedByAccount = memberB, status = ReservationStatus.PENDING_APPROVAL)
        day12.bookings.add(bMember)
        day13.bookings.add(bGuest)

        val passCharge = StayCharge(id = 600L, chargeKind = StayChargeKind.PASS_FEE, memberSeasonPass = passA, amountKrw = 100000, paymentStatus = StayChargeStatus.PAID)
        val memberUsageCharge = StayCharge(id = 601L, chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = bMember, amountKrw = 10000, paymentStatus = StayChargeStatus.UNPAID)
        val guestUsageCharge = StayCharge(id = 602L, chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = bGuest, amountKrw = 25000, paymentStatus = StayChargeStatus.UNPAID)

        val penaltyNote = CrewMemberManagerNote(id = 700L, membership = mA, category = ManagerNoteCategory.CLEANING, penaltyDelta = 1, content = "청소 미흡", author = manager)

        val campEvent = Event(
            id = 800L, title = "겨울 정기 캠프", activityType = "CAMP",
            startsAt = LocalDateTime.of(2026, 12, 12, 9, 0), endsAt = LocalDateTime.of(2026, 12, 13, 18, 0),
            capacity = 30, status = EventStatus.OPEN, visibilityType = VisibilityType.CREW_LIMITED,
            joinPolicy = JoinPolicy.INSTANT, createdByUserId = 1L,
            organizerGroup = EventOrganizerGroup(id = 90L, name = "Alpine"), hostCrew = crew, showOnSeasonCalendar = true
        )

        whenever(crewRepository.findById(10L)).thenReturn(Optional.of(crew))
        whenever(seasonHouseService.requireActiveLinkForCrew(10L)).thenReturn(link)
        whenever(seasonHouseService.activeLinksForHouse(2000L)).thenReturn(listOf(link))
        whenever(dayRepository.findBySeasonHouseAndReservationDateBetweenOrderByReservationDateAsc(house, LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 13)))
            .thenReturn(listOf(day12, day13))
        whenever(membershipRepository.findAllByCrewIdAndStatus(10L, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(mA, mB))
        whenever(profileRepository.findByAccountIdIn(any())).thenReturn(
            listOf(
                AccountProfile(accountId = 2L, account = memberA, displayName = "한지우", studentNumber = "24", gender = ProfileGender.FEMALE),
                AccountProfile(accountId = 3L, account = memberB, displayName = "강민준", studentNumber = "22", gender = ProfileGender.MALE)
            )
        )
        whenever(passRepository.findAllByMembershipIdInOrderByStartsOnDesc(listOf(20L, 21L))).thenReturn(listOf(passA))
        whenever(bookingRepository.summarizePassUsage(10L, listOf(20L, 21L), LocalDate.of(2026, 12, 12))).thenReturn(emptyList())
        whenever(chargeRepository.findAllByMemberSeasonPassIdIn(listOf(300L))).thenReturn(listOf(passCharge))
        whenever(chargeRepository.findAllByReservationIdIn(listOf(400L, 401L))).thenReturn(listOf(memberUsageCharge, guestUsageCharge))
        whenever(noteRepository.findAllByMembershipIdInAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(listOf(20L, 21L))).thenReturn(listOf(penaltyNote))
        whenever(eventRepository.findSeasonCalendarEvents(any(), any(), any())).thenReturn(listOf(campEvent))
        whenever(passPlanRepository.findAllByCrewIdOrderByActiveDescStartsOnDescIdDesc(10L)).thenReturn(emptyList())

        val matrix = service.getMatrix(1L, 10L, LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 13))

        // Korean alphabetical ordering: 강민준 before 한지우
        assertThat(matrix.members.map { it.name }).containsExactly("강민준", "한지우")
        val han = matrix.members[1]
        assertThat(han.penaltyPoints).isEqualTo(1)
        assertThat(han.pass?.passCharge?.paymentStatus).isEqualTo(StayChargeStatus.PAID)
        assertThat(han.cells["2026-12-12"]?.usageCharge?.paymentStatus).isEqualTo(StayChargeStatus.UNPAID)
        assertThat(han.cells["2026-12-12"]?.usageCharge?.amountKrw).isEqualTo(10000)

        // 1.2 Cutoff at 04:00 KST: at 05:00 KST on 12/12, 12/12 is pastCutoff=true and 12/13 is pastCutoff=false
        assertThat(matrix.days[0].pastCutoff).isTrue()
        assertThat(matrix.days[1].pastCutoff).isFalse()

        // 1.4 Unified all-season event banner
        assertThat(matrix.internalEvents.map { it.title }).containsExactly("겨울 정기 캠프")

        // 1.5 Verified external guest with masked phone and inviter
        assertThat(matrix.guests).hasSize(1)
        assertThat(matrix.guests[0].name).isEqualTo("강게스트")
        assertThat(matrix.guests[0].maskedPhone).isEqualTo("***-****-5678")
        assertThat(matrix.guests[0].invitedByName).isEqualTo("강민준")
        assertThat(matrix.guests[0].cells["2026-12-13"]?.status).isEqualTo(ReservationStatus.PENDING_APPROVAL)
    }

    @Test
    fun updatePolicyAppliesCutoffAndGuestRules() {
        val crew = CoreCrew(id = 10L, name = "Alpine", status = CrewStatus.ACTIVE, dailyCapacity = 12, crewPin = "1234", crewPinHash = "h")
        val link = crew.requireActiveSeasonHouseLink().also { it.id = 1000L; it.seasonHouse.id = 2000L }
        val house = link.seasonHouse
        whenever(seasonHouseService.requireActiveLinkForCrew(10L)).thenReturn(link)
        whenever(seasonHouseService.updateHousePolicy(any(), any(), any())).thenAnswer { inv ->
            val cmd = inv.getArgument<SeasonHouseService.UpdateHousePolicyCommand>(2)
            cmd.openDayOfWeek?.let { house.openDayOfWeek = it }
            cmd.openTimeKst?.let { house.openTimeKst = it }
            cmd.openOffsetDays?.let { house.openOffsetDays = it }
            cmd.cancelCutoffDayOffset?.let { house.cancelCutoffDayOffset = it }
            cmd.cancelCutoffTimeKst?.let { house.cancelCutoffTimeKst = it }
            cmd.guestDailyCapacity?.let { house.guestDailyCapacity = it }
            null
        }
        whenever(seasonHouseService.updateCrewLink(any(), any(), any(), any())).thenAnswer { inv ->
            val cmd = inv.getArgument<SeasonHouseService.UpdateHouseCrewLinkCommand>(3)
            cmd.guestApprovalMode?.let { link.guestApprovalMode = it }
            cmd.guestPerNightFeeKrw?.let { link.guestPerNightFeeKrw = it }
            null
        }

        val updated = service.updatePolicy(
            1L, 10L,
            SeasonHouseMatrixService.UpdatePolicyCommand(
                openDayOfWeek = DayOfWeek.WEDNESDAY,
                openTimeKst = LocalTime.of(20, 0),
                openOffsetDays = 7,
                cancelCutoffDayOffset = -1,
                cancelCutoffTimeKst = LocalTime.of(22, 0),
                guestApprovalMode = GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL,
                guestDailyCapacity = 3,
                guestPerNightFeeKrw = 25000
            )
        )

        assertThat(updated.openDayOfWeek).isEqualTo(DayOfWeek.WEDNESDAY)
        assertThat(updated.cancelCutoffDayOffset).isEqualTo(-1)
        assertThat(updated.cancelCutoffTimeKst).isEqualTo(LocalTime.of(22, 0))
        assertThat(updated.guestApprovalMode).isEqualTo(GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL)
        assertThat(updated.guestDailyCapacity).isEqualTo(3)
        assertThat(updated.guestPerNightFeeKrw).isEqualTo(25000)
    }

    @Test
    fun addMemberNotePersistsOccurredOnDate() {
        val crew = CoreCrew(id = 10L, name = "Alpine", status = CrewStatus.ACTIVE, dailyCapacity = 12, crewPin = "1234", crewPinHash = "h")
        val manager = Account(id = 1L, status = AccountStatus.ACTIVE)
        val member = Account(id = 2L, status = AccountStatus.ACTIVE)
        val membership = CrewMembership(id = 20L, account = member, crew = crew, role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.of(2026, 10, 1, 0, 0))
        whenever(membershipRepository.findById(20L)).thenReturn(Optional.of(membership))
        whenever(accountRepository.findById(1L)).thenReturn(Optional.of(manager))
        whenever(profileRepository.findByAccount(manager)).thenReturn(Optional.of(AccountProfile(accountId = 1L, account = manager, displayName = "운영진A", gender = ProfileGender.MALE)))
        whenever(noteRepository.save(any<CrewMemberManagerNote>())).thenAnswer { inv ->
            val note = inv.getArgument<CrewMemberManagerNote>(0)
            note.id = 901L
            note
        }

        val created = service.addMemberNote(
            1L, 10L, 20L,
            SeasonHouseMatrixService.AddManagerNoteCommand(
                category = ManagerNoteCategory.CLEANING,
                occurredOn = LocalDate.of(2026, 12, 8),
                penaltyDelta = 0,
                content = "대청소 분리수거 담당 완료"
            )
        )

        assertThat(created.occurredOn).isEqualTo(LocalDate.of(2026, 12, 8))
        assertThat(created.category).isEqualTo(ManagerNoteCategory.CLEANING)
        assertThat(created.authorName).isEqualTo("운영진A")
    }
}
