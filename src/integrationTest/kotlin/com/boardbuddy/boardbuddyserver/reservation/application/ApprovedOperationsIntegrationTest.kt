package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.application.AccountService
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.application.CrewMemberRemovalService
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import com.boardbuddy.boardbuddyserver.crew.application.CrewService
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.http.MediaType
import org.springframework.transaction.support.TransactionTemplate
import java.time.*
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
class ApprovedOperationsIntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var bookings: ReservationBookingRepository
    @Autowired lateinit var guests: ReservationGuestRepository
    @Autowired lateinit var charges: StayChargeRepository
    @Autowired lateinit var logs: ManagerActionLogRepository
    @Autowired lateinit var removal: CrewMemberRemovalService
    @Autowired lateinit var crewService: CrewService
    @Autowired lateinit var access: CrewPermissionService
    @Autowired lateinit var accountService: AccountService
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var phones: VerifiedPhoneIdentityRepository
    @Autowired lateinit var consents: AccountConsentRepository
    @Autowired lateinit var policies: SeasonHousePolicyService
    @Autowired lateinit var matrix: SeasonHouseMatrixService
    @Autowired lateinit var usage: SeasonUsageService
    @Autowired lateinit var jdbc: org.springframework.jdbc.core.JdbcTemplate
    @Autowired lateinit var transactions: org.springframework.transaction.PlatformTransactionManager

    @Test fun policyEndpointPreservesExactSevenNightsAndRejectsStaleSharedVersion() {
        val f = fixture()
        val endpoint = "/api/crews/${f.crew.id}/season-house/policy"
        mvc.perform(put(endpoint).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"alwaysOpen":true,"bookingWindowDays":7,"windowCountVersion":2}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.bookingWindowDays").value(7))
        val saved = policies.get(f.manager.account.id!!, f.crew.id!!)
        mvc.perform(put(endpoint).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"expectedVersion":${saved.version},"bookingWindowDays":7,"dailyCapacity":15}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.bookingWindowDays").value(7))
        mvc.perform(put(endpoint).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"expectedVersion":${saved.version},"dailyCapacity":10}"""))
            .andExpect(status().isConflict)
        assertThat(policies.get(f.manager.account.id!!, f.crew.id!!).dailyCapacity).isEqualTo(15)
    }

    @Test fun removalPreservesHistoryRevokesAccessAndCannotRemoveARejoinedMembershipOnRetry() {
        val f = fixture()
        val yesterday = today().minusDays(1)
        val booking = booking(f, yesterday, ReservationStatus.CONFIRMED)
        val url = "/api/crews/${f.crew.id}/memberships/${f.member.id}/removal"
        mvc.perform(post(url).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"운영 규칙 위반"}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.alreadyRemoved").value(true))
        assertThat(memberships.findById(f.member.id!!).orElseThrow().status).isEqualTo(CrewMembershipStatus.REMOVED)
        assertThat(bookings.existsById(booking.id!!)).isTrue()
        assertThat(accounts.findById(f.member.account.id!!).orElseThrow().isActive()).isTrue()
        mvc.perform(get("/api/crews/${f.crew.id}").header("Authorization", bearer(f.member.account))).andExpect(status().isForbidden)
        val joined = memberships.saveAndFlush(CrewMembership(account = f.member.account, crew = f.crew, role = CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
        mvc.perform(post(url).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"중복 요청"}"""))
            .andExpect(status().isOk)
        assertThat(memberships.findById(joined.id!!).orElseThrow().status).isEqualTo(CrewMembershipStatus.ACTIVE)
        assertThat(logs.findAllPersonalActivity(f.member.account.id!!).count { it.actionType == "CREW_MEMBER_REMOVED" }).isEqualTo(1)
    }

    /** 항상 동의 lasts until the member leaves the crew: the next crew's managers must ask again. */
    @Test fun standingPhoneConsentEndsWhenTheMemberLeavesOrIsRemoved() {
        fun leave(f: Fixture) = crewService.leaveCrew(f.member.account.id!!, f.crew.id!!)
        fun remove(f: Fixture) { removal.remove(f.captain.account.id!!, f.crew.id!!, f.member.id!!, "정리") }
        listOf(::leave, ::remove).forEachIndexed { i, end ->
            val f = fixture()
            val next = fixture()
            val memberId = f.member.account.id!!
            val phone = "+82105555880$i"
            TransactionTemplate(transactions).executeWithoutResult {
                val account = accounts.findById(memberId).orElseThrow()
                profiles.save(AccountProfile(account = account, displayName = "공개 회원", gender = ProfileGender.MALE))
                phones.save(VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = phone, verifiedAt = LocalDateTime.now()))
            }
            fun seenBy(manager: CrewMembership) = access.listCrewMemberAccess(manager.account.id!!, manager.crew.id!!)
                .single { it.accountId == memberId }.phoneNumber
            accountService.updatePhoneSharing(memberId, true, "2026-12-23")
            assertThat(seenBy(f.manager)).isEqualTo(phone)

            end(f)
            memberships.saveAndFlush(CrewMembership(account = f.member.account, crew = next.crew, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))

            assertThat(seenBy(next.manager)).isNull()
            assertThat(consents.findAllByAccountIdOrderByIdAsc(memberId).map { Triple(it.kind, it.agreed, it.documentVersion) }).containsExactly(
                Triple(AccountConsentKind.PHONE_SHARING_ALWAYS, true, "2026-12-23"),
                Triple(AccountConsentKind.PHONE_SHARING_ALWAYS, false, null)
            )
            // The member can still choose it again for the new crew.
            accountService.updatePhoneSharing(memberId, true, "2026-12-23")
            assertThat(seenBy(next.manager)).isEqualTo(phone)
        }
        // Someone who never chose it gets no history row.
        val quiet = fixture()
        leave(quiet)
        assertThat(consents.findAllByAccountIdOrderByIdAsc(quiet.member.account.id!!)).isEmpty()
    }

    /** A profile change that started earlier (it waits for a school e-mail to be sent) commits after the member left. */
    @Test fun aSlowProfileChangeDoesNotRestoreAnEndedPhoneConsent() {
        val f = fixture()
        val memberId = f.member.account.id!!
        TransactionTemplate(transactions).executeWithoutResult {
            profiles.save(AccountProfile(account = accounts.findById(memberId).orElseThrow(), displayName = "회원", gender = ProfileGender.MALE))
        }
        accountService.updatePhoneSharing(memberId, true, "2026-12-23")
        val meanwhile = TransactionTemplate(transactions).apply { propagationBehavior = org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW }
        TransactionTemplate(transactions).executeWithoutResult {
            val profile = profiles.findById(memberId).orElseThrow()
            profile.updateEmail("new@university.example")
            meanwhile.executeWithoutResult { crewService.leaveCrew(memberId, f.crew.id!!) }
        }

        val saved = profiles.findById(memberId).orElseThrow()
        assertThat(saved.email).isEqualTo("new@university.example")
        assertThat(saved.phoneSharingAlways).isFalse()
    }

    /** ops/releases/phone-consent-cleanup: members who left before leaving ended 항상 동의. */
    @Test fun phoneConsentCleanupEndsOnlyConsentGivenBeforeLeavingACrew() {
        fun sql(name: String) = java.io.File("ops/releases/phone-consent-cleanup/$name.sql").readText()
        fun member(leftAt: LocalDateTime?, consentedAt: LocalDateTime?, rejoined: Boolean = false): Long {
            val f = fixture()
            val account = f.member.account
            TransactionTemplate(transactions).executeWithoutResult {
                profiles.save(AccountProfile(account = accounts.findById(account.id!!).orElseThrow(), displayName = "회원",
                    gender = ProfileGender.MALE, phoneSharingAlways = true))
            }
            consentedAt?.let { consents.saveAndFlush(AccountConsent(accountId = account.id!!, kind = AccountConsentKind.PHONE_SHARING_ALWAYS, agreed = true, recordedAt = it)) }
            leftAt?.let { f.member.leave(it); memberships.saveAndFlush(f.member) }
            if (rejoined) memberships.saveAndFlush(CrewMembership(account = account, crew = fixture().crew, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
            return account.id!!
        }
        val left = LocalDateTime.now().minusDays(3)
        val ended = listOf(member(left, left.minusDays(1)), member(left, left.minusDays(1), rejoined = true), member(left, null))
        val kept = listOf(member(null, left), member(null, null), member(left, left.plusDays(1), rejoined = true))
        fun preview() = jdbc.queryForMap(sql("preview")).values.map { (it as Number).toInt() }

        assertThat(preview()).containsExactly(3, 1)
        repeat(2) {
            TransactionTemplate(transactions).executeWithoutResult {
                sql("apply").lines().filterNot { line -> line.startsWith("--") }.joinToString("\n").split(";")
                    .map(String::trim).filterNot { statement -> statement in listOf("", "START TRANSACTION", "COMMIT") }.forEach(jdbc::execute)
            }
        }
        assertThat(preview()).containsExactly(0, 0)
        assertThat(ended.map { profiles.findById(it).orElseThrow().phoneSharingAlways }).containsOnly(false)
        assertThat(ended.map { id -> consents.findAllByAccountIdOrderByIdAsc(id).count { !it.agreed } }).containsOnly(1)
        assertThat(kept.map { profiles.findById(it).orElseThrow().phoneSharingAlways }).containsOnly(true)
        assertThat(kept.flatMap { id -> consents.findAllByAccountIdOrderByIdAsc(id).filter { !it.agreed } }).isEmpty()
    }

    @Test fun removalBlocksFutureWaitingAndProtectsManagersCaptainSelfAndOtherCrews() {
        val f = fixture()
        booking(f, today().plusDays(1), ReservationStatus.WAITING)
        val base = "/api/crews/${f.crew.id}/memberships/"
        mvc.perform(post("$base${f.member.id}/removal").header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"정리"}"""))
            .andExpect(status().isBadRequest)
        assertThat(memberships.findById(f.member.id!!).orElseThrow().status).isEqualTo(CrewMembershipStatus.ACTIVE)
        val peer = member(f.crew, CrewRole.CREW_MANAGER)
        for (target in listOf(f.captain, f.manager, peer)) mvc.perform(post("$base${target.id}/removal").header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"정리"}"""))
            .andExpect(status().isForbidden)
        mvc.perform(post("$base${peer.id}/removal").header("Authorization", bearer(f.captain.account)).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"운영진 정리"}"""))
            .andExpect(status().isOk)
        val other = fixture()
        mvc.perform(post("$base${other.member.id}/removal").header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"다른 크루"}"""))
            .andExpect(status().isNotFound)
        mvc.perform(get("$base${f.member.id}/removal-impact").header("Authorization", bearer(f.member.account)))
            .andExpect(status().isForbidden)
    }

    @Test fun waivedAndRefundedChargesSurviveCalendarReadsAndLegacyWritesWhileCasRejectsStaleUndo() {
        val f = fixture()
        val date = today().plusDays(2)
        val guest = guests.saveAndFlush(ReservationGuest(name = "게스트", normalizedPhoneNumber = "+8210${System.nanoTime().toString().takeLast(8)}", phoneVerifiedAt = LocalDateTime.now()))
        val day = days.saveAndFlush(ReservationDay(seasonHouse = f.crew.requireActiveSeasonHouse(), reservationDate = date))
        val booking = bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = f.crew, guest = guest, requestedByAccount = f.manager.account, status = ReservationStatus.CONFIRMED))
        val charge = charges.saveAndFlush(StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = booking, paymentStatus = StayChargeStatus.WAIVED, amountKrw = 15000, note = "보존할 메모"))
        mvc.perform(get("/api/crews/${f.crew.id}/reservations/days/$date").header("Authorization", bearer(f.manager.account)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.reservations[0].settlementStatus").value("WAIVED"))
        mvc.perform(patch("/api/crews/${f.crew.id}/reservations/${booking.id}/management").header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"paymentStatus":"PAID"}"""))
            .andExpect(status().isConflict)
        val before = charges.findById(charge.id!!).orElseThrow().updatedAt!!.truncatedTo(java.time.temporal.ChronoUnit.MICROS)
        val url = "/api/crews/${f.crew.id}/season-house/charges"
        val body = """{"chargeKind":"STAY_USAGE_FEE","reservationId":${booking.id},"paymentStatus":"REFUNDED","checkExpectedPaymentStatus":true,"expectedPaymentStatus":"WAIVED","expectedUpdatedAt":"$before","preserveDetails":true}"""
        mvc.perform(put(url).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk)
        mvc.perform(put(url).header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isConflict)
        val saved = charges.findById(charge.id!!).orElseThrow()
        assertThat(saved.paymentStatus).isEqualTo(StayChargeStatus.REFUNDED)
        assertThat(saved.amountKrw).isEqualTo(15000)
        assertThat(saved.note).isEqualTo("보존할 메모")
    }

    @Test fun policyPreviewIsReadOnlyAndExplicitConversionKeepsTheLegacyAlwaysOpenRange() {
        val f = fixture()
        val base = "/api/crews/${f.crew.id}/season-house"
        mvc.perform(get("$base/policy").header("Authorization", bearer(f.manager.account))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bookingWindowDays").value(8))
        val draft = """{"alwaysOpen":false,"openDayOfWeek":"WEDNESDAY","openTimeKst":"20:00","openOffsetDays":7,"bookingWindowDays":7,"windowCountVersion":2}"""
        mvc.perform(post("$base/policy/preview").header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content(draft))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.next").exists())
        assertThat(crews.findById(f.crew.id!!).orElseThrow().reservationOpenDay).isNull()
        mvc.perform(put("$base/policy").header("Authorization", bearer(f.manager.account)).contentType(MediaType.APPLICATION_JSON).content("""{"alwaysOpen":true,"bookingWindowDays":8,"windowCountVersion":2}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.bookingWindowDays").value(8))
        val policy = crews.findById(f.crew.id!!).orElseThrow().requireActiveSeasonHouse()
        assertThat(policy.windowCountVersion).isEqualTo(2)
        assertThat(ReservationSchedule.window(policy, LocalDateTime.of(2026, 12, 1, 0, 0)).endsOn).isEqualTo(LocalDate.of(2026, 12, 8))
    }

    @Test fun fullRangeSummaryIncludesPasslessZeroUseAndCompletesPastStaysAutomatically() {
        val f = fixture()
        val start = today().minusDays(60)
        booking(f, start, ReservationStatus.CONFIRMED, true)
        booking(f, today().minusDays(1), ReservationStatus.CONFIRMED)
        booking(f, today().plusDays(2), ReservationStatus.CONFIRMED)
        booking(f, today().plusDays(3), ReservationStatus.WAITING)
        booking(f, today().plusDays(4), ReservationStatus.CANCELED)
        val result = usage.summary(f.manager.account.id!!, f.crew.id!!, start, today().plusDays(10))
        val row = result.members.single { it.id == f.member.account.id }
        // Yesterday's confirmed stay is completed without a manager marking it.
        assertThat(row.completedNights).isEqualTo(2)
        assertThat(row.uncompletedPastNights).isZero()
        assertThat(row.upcomingNights).isEqualTo(1)
        assertThat(row.waitingNights).isEqualTo(1)
        assertThat(result.members.single { it.id == f.captain.account.id }.completedNights).isZero()
    }

    @Test fun memberLockSerializesRemovalAgainstAFutureBookingCommittedInAnotherTransaction() {
        val f = fixture()
        val locked = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val attempted = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val writer = pool.submit {
                org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult {
                    memberships.lockActiveMember(f.crew.id!!, f.member.account.id!!).orElseThrow()
                    booking(f, today().plusDays(3), ReservationStatus.WAITING)
                    locked.countDown()
                    check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                }
            }
            check(locked.await(10, java.util.concurrent.TimeUnit.SECONDS))
            val remover = pool.submit<Any> {
                attempted.countDown()
                removal.remove(f.manager.account.id!!, f.crew.id!!, f.member.id!!, "동시 처리 검증")
            }
            check(attempted.await(10, java.util.concurrent.TimeUnit.SECONDS))
            release.countDown()
            writer.get(10, java.util.concurrent.TimeUnit.SECONDS)
            org.assertj.core.api.Assertions.assertThatThrownBy { remover.get(10, java.util.concurrent.TimeUnit.SECONDS) }
                .hasCauseInstanceOf(IllegalArgumentException::class.java).hasStackTraceContaining("미래 숙박 예약·대기")
            assertThat(memberships.findById(f.member.id!!).orElseThrow().status).isEqualTo(CrewMembershipStatus.ACTIVE)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun operationsTodayCountsOnlyWhatStillNeedsAManager() {
        val f = fixture()
        val tonight = booking(f, today(), ReservationStatus.CONFIRMED)
        val passStay = booking(f, today().plusDays(1), ReservationStatus.CONFIRMED)
        charges.saveAndFlush(StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = tonight, amountKrw = 15000, paymentStatus = StayChargeStatus.UNPAID))
        // A pass holder's 0원 row is nothing to collect and must not count as unpaid.
        charges.saveAndFlush(StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = passStay, amountKrw = 0, paymentStatus = StayChargeStatus.UNPAID))
        mvc.perform(get("/api/crews/${f.crew.id}/operations/today").header("Authorization", bearer(f.manager.account)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unpaidCharges").value(1))
            .andExpect(jsonPath("$.data.staysTonight").value(1))
            .andExpect(jsonPath("$.data.pendingJoinRequests").value(0))
        mvc.perform(get("/api/crews/${f.crew.id}/operations/members/${f.member.account.id}/unpaid").header("Authorization", bearer(f.manager.account)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.unpaidCount").value(1))
        mvc.perform(get("/api/crews/${f.crew.id}/operations/today").header("Authorization", bearer(f.member.account)))
            .andExpect(status().isForbidden)
    }

    private fun fixture(): Fixture {
        val crew = crews.saveAndFlush(CoreCrew(name = "Approved-${UUID.randomUUID()}", status = CrewStatus.ACTIVE, crewPin = "1234", crewPinHash = "h"))
        return Fixture(crew, member(crew, CrewRole.CREW_CAPTAIN), member(crew, CrewRole.CREW_MANAGER), member(crew, CrewRole.CREW_MEMBER))
    }
    private fun member(crew: CoreCrew, role: CrewRole): CrewMembership {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        return memberships.saveAndFlush(CrewMembership(account = account, crew = crew, role = role, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
    }
    private fun booking(f: Fixture, date: LocalDate, status: ReservationStatus, completed: Boolean = false): ReservationBooking {
        val day = days.saveAndFlush(ReservationDay(seasonHouse = f.crew.requireActiveSeasonHouse(), reservationDate = date))
        return bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = f.crew, participantAccount = f.member.account, requestedByAccount = f.member.account, status = status, stayCompleted = completed, waitlistPosition = if (status == ReservationStatus.WAITING) 1 else null))
    }
    private fun today() = LocalDate.now(ZoneId.of("Asia/Seoul"))
    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"
    data class Fixture(val crew: CoreCrew, val captain: CrewMembership, val manager: CrewMembership, val member: CrewMembership)
    companion object {
        private val mysql = IntegrationMySql("approved_operations")
        @JvmStatic @DynamicPropertySource fun properties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
