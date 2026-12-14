package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.notification.application.NotificationService
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.*
import java.util.UUID
import java.util.concurrent.*

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@Import(SeasonStayIntegrationTest.TimeConfig::class)
class SeasonStayIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("season_stay")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @TestConfiguration class TimeConfig {
        @Bean @Primary fun stayClock(): Clock = Clock.fixed(Instant.parse("2026-11-15T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    }
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var bookings: ReservationBookingRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var jobs: StayNotificationJobRepository
    @Autowired lateinit var passes: SeasonPassService
    @Autowired lateinit var service: ReservationBookingService
    @Autowired lateinit var delivery: StayNotificationService
    @Autowired lateinit var notifications: NotificationService
    @Autowired lateinit var notices: StayAnnouncementService
    @Autowired lateinit var management: SeasonPassManagementService
    @Autowired lateinit var jwt: com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
    @Autowired lateinit var mvc: org.springframework.test.web.servlet.MockMvc
    @Autowired lateinit var matrix: SeasonHouseMatrixService
    @Autowired lateinit var retention: com.boardbuddy.boardbuddyserver.account.application.PrivacyRetentionService
    @Autowired lateinit var notes: CrewMemberManagerNoteRepository
    @Autowired lateinit var houses: SeasonHouseService
    @Autowired lateinit var charges: StayChargeRepository
    @Autowired lateinit var jdbc: org.springframework.jdbc.core.JdbcTemplate
    private val today = LocalDate.of(2026,11,15)

    private fun crew(capacity: Int = 2) = crews.saveAndFlush(CoreCrew(name = "Stay ${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
        dailyCapacity = capacity, capacityLimited = true, reservationPeriodLimitDays = 0, crewPin = "1234", crewPinHash = "test"))
    private fun member(crew: CoreCrew, manager: Boolean = false): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        profiles.saveAndFlush(AccountProfile(account = account, displayName = "버디${account.id}", gender = ProfileGender.FEMALE))
        memberships.saveAndFlush(CrewMembership(account = account, crew = crew, role = if (manager) CrewRole.CREW_CAPTAIN else CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = today.atStartOfDay()))
        return account
    }
    private fun grant(manager: Account, crew: CoreCrew, account: Account, nights: Int? = 5) = passes.update(manager.id!!, crew.id!!, account.id!!,
        SeasonPassService.PassCommand(if (nights == null) "풀상주권" else "${nights}박권", today.minusDays(10), today.plusDays(100), nights))
    private fun reserve(account: Account, crew: CoreCrew, date: LocalDate = today.plusDays(1)) = service.reserveMember(account.id!!, crew.id!!, date, 1)

    @Test fun reservationMemoHistoryIsPrivateAndRejectsStaleEdits() {
        val c = crew(); val manager = member(c, true); val alice = member(c)
        grant(manager, c, alice)
        val id = reserve(alice, c).reservationId!!
        fun edit(previous: String, next: String?) =
            service.updateReservationManagementDetails(manager.id!!, c.id!!, id, null, next, previous)
        fun history(actor: Account) = service.reservationMemoHistory(actor.id!!, c.id!!, id)
        edit("", "one")
        edit("one", "two")
        org.junit.jupiter.api.assertThrows<org.springframework.dao.OptimisticLockingFailureException> { edit("one", "lost") }
        org.junit.jupiter.api.assertThrows<com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException> { history(alice) }
        org.assertj.core.api.Assertions.assertThat(history(manager).map { it.newContent }).containsExactly("two", "one")
        org.assertj.core.api.Assertions.assertThat(history(manager).first().previousContent).isEqualTo("one")
        fun revisionCount() = jdbc.queryForObject("SELECT COUNT(*) FROM manager_memo_revisions WHERE reservation_id=?", Int::class.java, id)
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM manager_action_logs WHERE manager_account_id=? AND action_type='RESERVATION_MEMO_UPDATED'",
            Int::class.java, manager.id)).isEqualTo(2)
        retention.runRetentionPass(today.plusDays(31).atStartOfDay())
        org.assertj.core.api.Assertions.assertThat(revisionCount()).isZero()
        edit("two", "three")
        edit("three", null)
        org.assertj.core.api.Assertions.assertThat(revisionCount()).isZero()
        org.assertj.core.api.Assertions.assertThat(history(manager)).isEmpty()
    }

    @Test fun crewPricedPaygHasNoPrepaidQuotaAndSnapshotsEachBookingFee() {
        val crew = crew(); val manager = member(crew, true); val alice = member(crew); val bob = member(crew)
        val house = houses.requireActiveLinkForCrew(crew.id!!).seasonHouse
        fun rate(value: Int) = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/season-houses/${house.id}/crews/${crew.id}")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(manager.id)}").contentType("application/json").content("""{"paygPerNightFeeKrw":$value}"""))
        rate(-1).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest)
        rate(15000).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/crews/${crew.id}/season-stays/passes/payg")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(manager.id)}").contentType("application/json")
            .content("""{"memberIds":[${alice.id},${bob.id}],"name":"방문형 이용권","totalNights":null}"""))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk)
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.updated").value(2))
        val summary = passes.summary(alice.id!!, crew.id!!, alice.id!!)
        assertThat(summary.passType).isEqualTo(SeasonPassType.PAYG)
        assertThat(summary.totalNights).isNull(); assertThat(summary.remainingNights).isNull()
        assertThat(summary.perNightFeeKrw).isEqualTo(15000)
        val booked = (1L..12L).map { reserve(alice, crew, today.plusDays(it)) }
        assertThat(booked.map { it.status }).containsOnly(ReservationStatus.CONFIRMED)
        assertThat(booked.map { charges.findByReservationId(it.reservationId!!).orElseThrow().amountKrw }).containsOnly(15000)
        assertThat(reserve(alice, crew).reservationId).isEqualTo(booked.first().reservationId)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stay_charges c JOIN reservations r ON r.id=c.reservation_id WHERE r.participant_account_id=?", Long::class.java, alice.id)).isEqualTo(12)
        rate(22000).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk)
        assertThat(charges.findByReservationId(booked.first().reservationId!!).orElseThrow().amountKrw).isEqualTo(15000)
        val next = reserve(alice, crew, today.plusDays(13))
        assertThat(charges.findByReservationId(next.reservationId!!).orElseThrow().amountKrw).isEqualTo(22000)
        assertThat(management.list(manager.id!!, crew.id!!, "", 0, 30).paygPerNightFeeKrw).isEqualTo(22000)
        assertThat(passes.summary(alice.id!!, crew.id!!, alice.id!!).reservedNights).isEqualTo(13)
    }

    @Test fun paygZeroRateAndLegacyEditsPreserveRecordedFeesAndPassType() {
        val crew = crew(); val manager = member(crew, true); val alice = member(crew)
        val house = houses.requireActiveLinkForCrew(crew.id!!).seasonHouse
        passes.update(manager.id!!, crew.id!!, alice.id!!, SeasonPassService.PassCommand("방문형", totalNights = null, passType = SeasonPassType.PAYG))
        val first = reserve(alice, crew)
        assertThat(charges.findByReservationId(first.reservationId!!).orElseThrow().amountKrw).isZero()
        houses.updateCrewLink(manager.id!!, house.id!!, crew.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(paygPerNightFeeKrw = 20000))
        passes.update(manager.id!!, crew.id!!, alice.id!!, SeasonPassService.PassCommand("이름만 수정", totalNights = null))
        assertThat(passes.summary(alice.id!!, crew.id!!, alice.id!!).passType).isEqualTo(SeasonPassType.PAYG)
        assertThat(reserve(alice, crew).reservationId).isEqualTo(first.reservationId)
        assertThat(charges.findByReservationId(first.reservationId!!).orElseThrow().amountKrw).isZero()
        assertThatThrownBy { passes.update(manager.id!!, crew.id!!, alice.id!!, SeasonPassService.PassCommand("잘못된 유형", totalNights = 5)) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { passes.update(alice.id!!, crew.id!!, alice.id!!, SeasonPassService.PassCommand("방문형", totalNights = null, passType = SeasonPassType.PAYG)) }.isInstanceOf(com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException::class.java)
        val switched = passes.update(manager.id!!, crew.id!!, alice.id!!, SeasonPassService.PassCommand("5박권", totalNights = 5, passType = SeasonPassType.ALLOWANCE))
        assertThat(switched.passType).isEqualTo(SeasonPassType.ALLOWANCE)
        assertThat(switched.remainingNights).isEqualTo(4)
    }

    @Test fun managerNoteEditingPreservesLedgerAndAuthorAndRejectsStaleOrUnauthorizedWrites() {
        val crew = crew(); val manager = member(crew, true); val otherManager = member(crew, true); val alice = member(crew)
        val membership = memberships.findByAccountAndCrewAndStatus(alice, crew, CrewMembershipStatus.ACTIVE).orElseThrow()
        val original = matrix.addMemberNote(manager.id!!, crew.id!!, membership.id!!,
            SeasonHouseMatrixService.AddManagerNoteCommand(category = ManagerNoteCategory.PENALTY, penaltyDelta = 2, content = "Original note"))
        val path = "/api/crews/${crew.id}/season-house/members/${membership.id}/notes/${original.id}"
        fun patchNote(actor: Account, expected: String, content: String) = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(path)
            .header("Authorization", "Bearer ${jwt.generateAccessToken(actor.id)}").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content("""{"content":"$content","expectedContent":"$expected"}"""))
        patchNote(otherManager, "Original note", "Revised note").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path.substringBeforeLast('/'))
            .header("Authorization", "Bearer ${jwt.generateAccessToken(manager.id)}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].content").value("Revised note"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].penaltyDelta").value(2))
        val persisted = notes.findById(original.id).orElseThrow()
        assertThat(persisted.author.id).isEqualTo(manager.id)
        assertThat(persisted.createdAt).isEqualTo(original.createdAt)
        patchNote(manager, "Original note", "Stale overwrite").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict)
        patchNote(alice, "Revised note", "Unauthorized").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden)
        patchNote(member(crew(), true), "Revised note", "Other crew").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden)
        patchNote(manager, "Revised note", "  ").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest)
        fun history(actor: Account) = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("$path/history")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(actor.id)}"))
        history(manager).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].previousContent").value("Original note"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].newContent").value("Revised note"))
        history(alice).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden)
        matrix.deleteMemberNote(manager.id!!, crew.id!!, membership.id!!, original.id)
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM manager_memo_revisions WHERE note_id=?", Int::class.java, original.id)).isZero()
        history(manager).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound)
        patchNote(manager, "Revised note", "Restore deleted").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound)
    }

    @Test fun dateFreeAssignmentPreservesEachMembersWindowAndCommittedNightsAtomically() {
        val crew = crew(20); val manager = member(crew,true); val bob = member(crew); val alice = member(crew)
        val original = grant(manager,crew,alice,5)
        reserve(alice,crew); reserve(alice,crew,today.plusDays(2))
        val historicDay = days.saveAndFlush(ReservationDay(seasonHouse=crew.requireActiveSeasonHouse(),reservationDate=today.minusDays(1)))
        val historic = bookings.saveAndFlush(ReservationBooking(reservationDay=historicDay,bookingCrew=crew,participantAccount=alice,requestedByAccount=alice,status=ReservationStatus.CONFIRMED))
        passes.complete(manager.id!!,crew.id!!,historic.id!!,true)
        val automatic = SeasonPassService.PassCommand(name="10박권",totalNights=10)
        management.assign(manager.id!!,crew.id!!,listOf(alice.id!!,bob.id!!),automatic)
        val updated = passes.summary(alice.id!!,crew.id!!,alice.id!!)
        assertThat(updated.startsOn).isEqualTo(original.startsOn)
        assertThat(updated.endsOn).isEqualTo(original.endsOn)
        assertThat(updated.reservedNights).isEqualTo(2)
        assertThat(updated.usedNights).isEqualTo(1)
        assertThat(updated.remainingNights).isEqualTo(7)
        val registered = passes.summary(bob.id!!,crew.id!!,bob.id!!)
        assertThat(registered.startsOn).isEqualTo(LocalDate.of(2026,10,1))
        assertThat(registered.endsOn).isEqualTo(LocalDate.of(2027,3,31))
        // Assigning fewer nights than Alice's committed nights (3) still succeeds for all members;
        // existing bookings stay intact, remainingNights clamps to 0, and additional bookings are blocked.
        assertThat(management.assign(manager.id!!,crew.id!!,listOf(bob.id!!,alice.id!!),automatic.copy(name="1박권",totalNights=1))).isEqualTo(2)
        assertThat(passes.summary(bob.id!!,crew.id!!,bob.id!!).totalNights).isEqualTo(1)
        val aliceLowered = passes.summary(alice.id!!,crew.id!!,alice.id!!)
        assertThat(aliceLowered.totalNights).isEqualTo(1)
        assertThat(aliceLowered.usedNights).isEqualTo(1)
        assertThat(aliceLowered.reservedNights).isEqualTo(2)
        assertThat(aliceLowered.remainingNights).isEqualTo(0)
        assertThatThrownBy { reserve(alice,crew,today.plusDays(3)) }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test fun dateFreeHttpUpdatesRegisterNewSeasonAndKeepAuthorizationAndDateValidation() {
        val crew = crew(); val manager = member(crew,true); val applicant = member(crew)
        passes.update(manager.id!!,crew.id!!,applicant.id!!,
            SeasonPassService.PassCommand("지난 시즌",LocalDate.of(2025,10,1),LocalDate.of(2026,5,31),5))
        val path = "/api/crews/${crew.id}/season-stays/passes/${applicant.id}"
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
            .header("Authorization","Bearer ${jwt.generateAccessToken(manager.id!!)}")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"name\":\"10박권\",\"totalNights\":10}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk)
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.startsOn").value("2026-10-01"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.endsOn").value("2027-03-31"))
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
            .header("Authorization","Bearer ${jwt.generateAccessToken(applicant.id!!)}")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"name\":\"풀상주권\",\"totalNights\":null}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
            .header("Authorization","Bearer ${jwt.generateAccessToken(manager.id!!)}")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"name\":\"5박권\",\"totalNights\":5,\"startsOn\":\"2026-10-01\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/crews/${crew.id}/season-stays/passes")
            .header("Authorization","Bearer ${jwt.generateAccessToken(manager.id!!)}")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"memberIds\":[${applicant.id}],\"name\":\"풀상주권\",\"totalNights\":null}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk)
        assertThat(passes.summary(applicant.id!!,crew.id!!,applicant.id!!).totalNights).isNull()
        val legacy = member(crew)
        passes.update(manager.id!!,crew.id!!,legacy.id!!,
            SeasonPassService.PassCommand("이전 이용권",LocalDate.of(2026,10,1),today.minusDays(1),5))
        val renewed = passes.update(manager.id!!,crew.id!!,legacy.id!!,SeasonPassService.PassCommand(name="5박권",totalNights=5))
        assertThat(renewed.startsOn).isEqualTo(today)
        assertThat(renewed.endsOn).isEqualTo(LocalDate.of(2027,3,31))
    }

    @Test fun directorySearchBalancesAndHistoryAreBoundedAndCrewPrivate() {
        val crew = crew(); val manager = member(crew,true); val alice = member(crew); val bob = member(crew)
        val foreignCrew = crew(); val outsider = member(foreignCrew,true)
        grant(manager,crew,alice,5); grant(manager,crew,bob,null)
        val previous = days.saveAndFlush(ReservationDay(seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = today.minusDays(1)))
        val historic = bookings.saveAndFlush(ReservationBooking(reservationDay = previous, bookingCrew = crew, participantAccount = alice, requestedByAccount = alice, status = ReservationStatus.CONFIRMED))
        passes.complete(manager.id!!,crew.id!!,historic.id!!,true)
        reserve(alice,crew)
        val directory = management.list(manager.id!!,crew.id!!,"버디${alice.id}",0,30)
        assertThat(directory.items).hasSize(1)
        assertThat(directory.items.single().pass).isEqualTo(passes.summary(manager.id!!,crew.id!!,alice.id!!))
        assertThat(directory.items.single().pass.usedNights).isEqualTo(1)
        assertThat(management.list(manager.id!!,crew.id!!,"",0,1).items).hasSize(1)
        assertThat(management.list(manager.id!!,crew.id!!,"",0,1).total).isEqualTo(3)
        assertThat(management.history(manager.id!!,crew.id!!,alice.id!!,0,10).items.map { it.date }).contains(today.minusDays(1))
        assertThat(management.history(alice.id!!,crew.id!!,alice.id!!,0,10).items).hasSize(2)
        assertThatThrownBy { management.list(alice.id!!,crew.id!!,"",0,30) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { management.history(bob.id!!,crew.id!!,alice.id!!,0,10) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { management.list(outsider.id!!,crew.id!!,"",0,30) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { management.history(manager.id!!,crew.id!!,outsider.id!!,0,10) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { management.list(manager.id!!,crew.id!!,"",0,51) }.isInstanceOf(IllegalArgumentException::class.java)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/crews/${crew.id}/season-stays/passes"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/crews/${crew.id}/season-stays/passes")
            .header("Authorization","Bearer ${jwt.generateAccessToken(alice.id!!)}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden)
    }

    @Test fun bulkAssignmentSupportsManagersAndAllowsLowerQuotaWhileRollingBackInvalidTarget() {
        val crew = crew(20); val manager = member(crew,true); val alice = member(crew); val bob = member(crew)
        val membership = memberships.findAllByAccountIdAndStatus(manager.id!!,CrewMembershipStatus.ACTIVE).single()
        membership.role = CrewRole.CREW_MANAGER; memberships.saveAndFlush(membership)
        val command = SeasonPassService.PassCommand("5박권",today.minusDays(10),today.plusDays(100),5)
        assertThat(management.assign(manager.id!!,crew.id!!,listOf(alice.id!!,bob.id!!),command)).isEqualTo(2)
        reserve(bob,crew); reserve(bob,crew,today.plusDays(2))
        assertThat(management.assign(manager.id!!,crew.id!!,listOf(alice.id!!,bob.id!!),command.copy(name="1박권",totalNights=1))).isEqualTo(2)
        assertThat(passes.summary(manager.id!!,crew.id!!,alice.id!!).totalNights).isEqualTo(1)
        val bobSummary = passes.summary(manager.id!!,crew.id!!,bob.id!!)
        assertThat(bobSummary.totalNights).isEqualTo(1)
        assertThat(bobSummary.reservedNights).isEqualTo(2)
        assertThat(bobSummary.remainingNights).isEqualTo(0)
        val foreign = member(crew())
        assertThatThrownBy { management.assign(manager.id!!,crew.id!!,listOf(alice.id!!,foreign.id!!),command.copy(totalNights=null)) }.isInstanceOf(RuntimeException::class.java)
        assertThat(passes.summary(manager.id!!,crew.id!!,alice.id!!).totalNights).isEqualTo(1)
        assertThatThrownBy { management.assign(alice.id!!,crew.id!!,listOf(alice.id!!),command) }.isInstanceOf(RuntimeException::class.java)
        management.assign(manager.id!!,crew.id!!,listOf(alice.id!!,bob.id!!),command.copy(name="풀상주권",totalNights=null))
        assertThat(passes.summary(manager.id!!,crew.id!!,bob.id!!).totalNights).isNull()
    }

    @Test fun consentIsRequiredAndStoredAndOrdinaryMembersCannotGrantPasses() {
        val crew = crew(); val manager = member(crew,true); val member = member(crew)
        assertThatThrownBy { service.reserveMember(member.id!!, crew.id!!, today) }.hasMessageContaining("동의")
        assertThat(days.findBySeasonHouseAndReservationDate(crew.requireActiveSeasonHouse(), today)).isEmpty()
        assertThatThrownBy { grant(member, crew, member) }.isInstanceOf(RuntimeException::class.java)
        grant(manager, crew, member)
        val booking = bookings.findById(reserve(member, crew).reservationId!!).orElseThrow()
        assertThat(booking.stayPolicyVersion).isEqualTo(1)
        assertThat(booking.stayPolicyAcceptedAt).isEqualTo(today.atTime(12,0))
    }

    @Test fun concurrentDifferentDatesCannotOverspendOnePass() {
        val crew = crew(20); val manager = member(crew,true); val member = member(crew); grant(manager, crew, member)
        val gate = CountDownLatch(1); val pool = Executors.newFixedThreadPool(10)
        try {
            val futures = (1..10).map { offset -> pool.submit<Boolean> { gate.await(); runCatching { reserve(member, crew, today.plusDays(offset.toLong())) }.isSuccess } }
            gate.countDown()
            assertThat(futures.count { it.get(90, TimeUnit.SECONDS) }).isEqualTo(5)
            val summary = passes.summary(member.id!!, crew.id!!, member.id!!)
            assertThat(summary.remainingNights).isEqualTo(0)
            assertThat(summary.reservedNights).isEqualTo(5)
        } finally { pool.shutdownNow() }
    }

    @Test fun usedReservedAndRemainingAreSeparateAndCancellationReleasesOnlyHeldNight() {
        val crew = crew(); val manager = member(crew,true); val member = member(crew); grant(manager, crew, member)
        val old = days.saveAndFlush(ReservationDay(seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = today.minusDays(1)))
        val historic = bookings.saveAndFlush(ReservationBooking(reservationDay = old, bookingCrew = crew, participantAccount = member, requestedByAccount = member, status = ReservationStatus.CONFIRMED))
        passes.complete(manager.id!!, crew.id!!, historic.id!!, true)
        val result = reserve(member,crew)
        val summary = passes.summary(member.id!!,crew.id!!,member.id!!)
        assertThat(summary.usedNights).isEqualTo(1); assertThat(summary.reservedNights).isEqualTo(1); assertThat(summary.remainingNights).isEqualTo(3)
        service.cancelReservation(member.id!!,crew.id!!, result.reservationId!!)
        assertThat(passes.summary(member.id!!,crew.id!!,member.id!!).remainingNights).isEqualTo(4)
        assertThatThrownBy { passes.complete(member.id!!, crew.id!!, historic.id!!, false) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { passes.complete(manager.id!!, crew.id!!, reserve(member,crew,today.plusDays(2)).reservationId!!, true) }.hasMessageContaining("숙박일")
    }

    @Test fun waitlistDoesNotHoldQuotaAndPromotionRechecksQuotaAndDeliversExactlyOnce() {
        val crew = crew(1); val manager = member(crew,true); val owner = member(crew); val exhausted = member(crew); val next = member(crew)
        grant(manager,crew,exhausted,1); grant(manager,crew,next,5)
        val first = reserve(owner,crew)
        val waiting = reserve(exhausted,crew)
        val nextWaiting = reserve(next,crew)
        assertThat(waiting.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(passes.summary(exhausted.id!!,crew.id!!,exhausted.id!!).remainingNights).isEqualTo(1)
        reserve(exhausted,crew,today.plusDays(2))
        service.cancelReservation(owner.id!!,crew.id!!,first.reservationId!!)
        assertThat(bookings.findById(waiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.WAITING)
        assertThat(bookings.findById(nextWaiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        val job = jobs.findAll().single { it.reservation.id == nextWaiting.reservationId && it.type == "RESERVATION_PROMOTED" }
        delivery.deliver(job.id!!); delivery.deliver(job.id!!)
        val feed = notifications.feed(next.id!!,100)
        assertThat(feed.items.count { it.type == "RESERVATION_PROMOTED" }).isEqualTo(1)
        assertThat(feed.items.single().actionUrl).isEqualTo("?view=my_reservations&date=${today.plusDays(1)}")
        assertThat(feed.items.single().contextDate).isEqualTo(today.plusDays(1))
        assertThat(notifications.feed(exhausted.id!!,100).items).isEmpty()
    }

    @Test fun stayReminderRunsAfterTenKstAndCancelledBookingGetsNoReminder() {
        val crew = crew(); val manager = member(crew, true); val member = member(crew); val canceled = member(crew)
        val confirmed = reserve(member,crew,today); val removed = reserve(canceled,crew,today)
        assertThatThrownBy { service.cancelReservation(canceled.id!!,crew.id!!,removed.reservationId!!) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("취소 마감 시간")
        service.managerCancelReservation(manager.id!!,crew.id!!,removed.reservationId!!,"당일 일정 변경")
        val testJobs = jobs.findAll().filter { it.reservation.id in listOf(confirmed.reservationId,removed.reservationId) }
        assertThat(testJobs).hasSize(2)
        testJobs.forEach { assertThat(it.dueAt).isEqualTo(today.atTime(10,0)); delivery.deliver(it.id!!) }
        assertThat(notifications.feed(member.id!!,100).items.single().type).isEqualTo("STAY_REMINDER")
        assertThat(notifications.feed(canceled.id!!,100).items).isEmpty()
    }

    @Test fun failedDeliveryIsDeferredWithoutDiscardingBookingOrDuplicatingNotification() {
        val crew = crew(); val member = member(crew); val result = reserve(member,crew,today)
        val job = jobs.findAll().single { it.reservation.id == result.reservationId }
        delivery.retryLater(job.id!!)
        val retried = jobs.findById(job.id!!).orElseThrow()
        assertThat(retried.attempts).isEqualTo(1)
        assertThat(retried.processedAt).isNull()
        assertThat(retried.dueAt).isEqualTo(today.atTime(12,0,30))
        delivery.deliver(job.id!!)
        assertThat(notifications.feed(member.id!!,100).items).isEmpty()
        assertThat(bookings.findById(result.reservationId!!).orElseThrow().isConfirmed()).isTrue()
        retried.dueAt = today.atTime(12,0)
        jobs.saveAndFlush(retried)
        delivery.deliver(job.id!!); delivery.deliver(job.id!!)
        assertThat(notifications.feed(member.id!!,100).items).hasSize(1)
    }

    @Test fun quotaRestorationPromotesWaitingWithoutAnotherCancellationAndUnlimitedStillWaitsForCapacity() {
        val crew = crew(1); val manager = member(crew,true); val owner = member(crew); val waiting = member(crew)
        grant(manager,crew,waiting,1)
        val held = reserve(owner,crew)
        val pending = reserve(waiting,crew)
        reserve(waiting,crew,today.plusDays(2))
        service.cancelReservation(owner.id!!,crew.id!!,held.reservationId!!)
        assertThat(bookings.findById(pending.reservationId!!).orElseThrow().isWaiting()).isTrue()
        grant(manager,crew,waiting,5)
        val id = days.findBySeasonHouseAndReservationDate(crew.requireActiveSeasonHouse(),today.plusDays(1)).orElseThrow().id!!
        assertThat(days.promotionCandidateIds(today,0L,org.springframework.data.domain.PageRequest.of(0,50))).contains(id)
        service.reconcileWaitingDay(id)
        assertThat(bookings.findById(pending.reservationId!!).orElseThrow().isConfirmed()).isTrue()
        grant(manager,crew,owner,null)
        assertThat(reserve(owner,crew).status).isEqualTo(ReservationStatus.WAITING)
        assertThat(passes.summary(owner.id!!,crew.id!!,owner.id!!).remainingNights).isNull()
    }

    @Test fun announcementsSnapshotConfirmedRecipientsPrivateAndTrackReads() {
        val crew = crew(1); val manager = member(crew,true); val confirmed = member(crew); val waiting = member(crew)
        val result = reserve(confirmed,crew); reserve(waiting,crew)
        val sent = notices.send(manager.id!!,crew.id!!,today.plusDays(1),"숙박 안내","청소 담당을 확인해 주세요.")
        assertThat(sent.recipients.map { it.accountId }).containsExactly(confirmed.id!!)
        assertThatThrownBy { notices.send(waiting.id!!,crew.id!!,today.plusDays(1),"경고","private") }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { notices.list(waiting.id!!,crew.id!!,today.plusDays(1)) }.isInstanceOf(RuntimeException::class.java)
        val notification = notifications.feed(confirmed.id!!,100).items.single()
        assertThat(notifications.feed(waiting.id!!,100).items).isEmpty()
        assertThatThrownBy { notifications.markRead(waiting.id!!,notification.id!!) }.isInstanceOf(RuntimeException::class.java)
        notifications.markRead(confirmed.id!!,notification.id!!)
        service.cancelReservation(confirmed.id!!,crew.id!!,result.reservationId!!)
        val after = notices.list(manager.id!!,crew.id!!,today.plusDays(1)).single()
        assertThat(after.recipients.single().accountId).isEqualTo(confirmed.id)
        assertThat(after.recipients.single().read).isTrue()
    }
}
