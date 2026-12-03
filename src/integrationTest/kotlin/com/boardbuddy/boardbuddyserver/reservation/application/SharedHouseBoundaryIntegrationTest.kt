package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
@Import(SharedHouseBoundaryIntegrationTest.TimeConfig::class)
class SharedHouseBoundaryIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("shared_boundaries")
        private val sequence = AtomicInteger(10000000)
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @TestConfiguration class TimeConfig {
        @Bean @Primary fun boundaryClock(): Clock = Clock.fixed(Instant.parse("2026-11-15T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    }
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var houses: SeasonHouseRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var bookings: ReservationBookingRepository
    @Autowired lateinit var guests: ReservationGuestRepository
    @Autowired lateinit var charges: StayChargeRepository
    @Autowired lateinit var jobs: StayNotificationJobRepository
    @Autowired lateinit var service: SeasonHouseService
    @Autowired lateinit var booking: ReservationBookingService
    @Autowired lateinit var invitation: SeasonHouseInvitationService
    @Autowired lateinit var matrix: SeasonHouseMatrixService
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var transactions: PlatformTransactionManager
    private val today = LocalDate.of(2026, 11, 15)
    private val stay = today.plusDays(1)
    private fun token(account: Account) = "Bearer " + jwt.generateAccessToken(account.id!!)
    private fun crew() = crews.saveAndFlush(CoreCrew(name = "Boundary ${UUID.randomUUID().toString().take(8)}", status = CrewStatus.ACTIVE, dailyCapacity = 4, crewPin = "1234", crewPinHash = "test"))
    private fun member(crew: CoreCrew, manager: Boolean = false): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR))
        profiles.saveAndFlush(AccountProfile(account = account, displayName = "경계${account.id}", gender = ProfileGender.FEMALE))
        memberships.saveAndFlush(CrewMembership(account = account, crew = crew, role = if (manager) CrewRole.CREW_CAPTAIN else CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = today.atStartOfDay()))
        return account
    }
    private data class Fixture(val houseId: Long, val a: CoreCrew, val b: CoreCrew, val managerA: Account, val managerB: Account)
    private fun fixture(capacity: Int = 4): Fixture {
        val a = crew(); val b = crew(); val managerA = member(a, true); val managerB = member(b, true)
        val houseId = service.requireActiveLinkForCrew(a.id!!).seasonHouse.id!!
        service.updateHousePolicy(managerA.id!!, houseId, SeasonHouseService.UpdateHousePolicyCommand(alwaysOpen = true, bookingWindowDays = 0, dailyCapacity = capacity))
        val invite = invitation.create(managerA.id!!, houseId)
        invitation.accept(managerB.id!!, invite.token, replaceEmptyExisting = true)
        return Fixture(houseId, a, b, managerA, managerB)
    }
    private fun guest() = guests.saveAndFlush(ReservationGuest(name = "외부게스트", normalizedPhoneNumber = "+8210${sequence.incrementAndGet()}", phoneVerifiedAt = today.atStartOfDay()))

    @Test fun managerCancellationAndGuestReviewAreScopedToBookingCrewEvenInSharedHouse() {
        val f = fixture()
        val bBooking = booking.reserveMember(f.managerB.id!!, f.b.id!!, stay, 1)
        val override = "/api/crews/${f.a.id}/season-house/reservations/${bBooking.reservationId}/override"
        mvc.perform(delete(override).header("Authorization", token(f.managerA))).andExpect(status().isForbidden)
        mvc.perform(delete("/api/crews/${f.b.id}/season-house/reservations/${bBooking.reservationId}/override").header("Authorization", token(f.managerA))).andExpect(status().isForbidden)
        assertThat(bookings.findById(bBooking.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)

        service.updateCrewLink(f.managerB.id!!, f.houseId, f.b.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(guestApprovalMode = GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL))
        val pending = booking.reserveGuest(f.managerB.id!!, f.b.id!!, stay, guest().id!!, 1)
        for (approve in listOf(true, false)) {
            for (crewId in listOf(f.a.id, f.b.id)) {
                mvc.perform(post("/api/crews/$crewId/season-house/reservations/${pending.reservationId}/approval")
                    .header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON).content("""{"approve":$approve}"""))
                    .andExpect(status().isForbidden)
            }
        }
        assertThat(bookings.findById(pending.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.PENDING_APPROVAL)
        mvc.perform(post("/api/crews/${f.b.id}/season-house/reservations/${pending.reservationId}/approval")
            .header("Authorization", token(f.managerB)).contentType(MediaType.APPLICATION_JSON).content("""{"approve":true}"""))
            .andExpect(status().isOk)
        mvc.perform(delete("/api/crews/${f.b.id}/season-house/reservations/${bBooking.reservationId}/override").header("Authorization", token(f.managerB))).andExpect(status().isOk)
    }

    @Test fun platformAdminCanOverrideCrewBoundaryAndReadUnmaskedOptions() {
        val f = fixture()
        service.updateCrewLink(f.managerB.id!!, f.houseId, f.b.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(guestPerNightFeeKrw = 25300, guestApprovalMode = GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL))
        val admin = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val pending = booking.reserveGuest(f.managerB.id!!, f.b.id!!, stay, guest().id!!, 1)
        mvc.perform(post("/api/crews/${f.a.id}/season-house/reservations/${pending.reservationId}/approval")
            .header("Authorization", token(admin)).contentType(MediaType.APPLICATION_JSON).content("""{"approve":true}"""))
            .andExpect(status().isOk)
        mvc.perform(delete("/api/crews/${f.a.id}/season-house/reservations/${pending.reservationId}/override").header("Authorization", token(admin))).andExpect(status().isOk)
        assertThat(service.getHouse(admin.id!!, f.houseId).crews.single { it.crewId == f.b.id }.guestPerNightFeeKrw).isEqualTo(25300)
    }

    @Test fun partnerLocalOptionsAndGuestContactMetadataAreMaskedInHttpAndMatrix() {
        val f = fixture()
        service.updateCrewLink(f.managerB.id!!, f.houseId, f.b.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(guestPerNightFeeKrw = 25300, teachingEnabled = true))
        booking.reserveGuest(f.managerB.id!!, f.b.id!!, stay, guest().id!!, 1)
        val own = service.getHouse(f.managerB.id!!, f.houseId).crews.single { it.crewId == f.b.id }
        val partner = service.getHouse(f.managerA.id!!, f.houseId).crews.single { it.crewId == f.b.id }
        assertThat(own.guestPerNightFeeKrw).isEqualTo(25300)
        assertThat(partner.teachingEnabled).isNull(); assertThat(partner.guestEnabled).isNull()
        assertThat(partner.guestApprovalMode).isNull(); assertThat(partner.guestPerNightFeeKrw).isNull()
        mvc.perform(get("/api/season-houses/${f.houseId}").header("Authorization", token(f.managerA)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.crews[1].guestPerNightFeeKrw").doesNotExist())
            .andExpect(jsonPath("$.data.crews[1].teachingEnabled").doesNotExist())
        val visibleGuest = matrix.getMatrix(f.managerA.id!!, f.a.id!!, stay, stay).guests.single()
        assertThat(visibleGuest.cells.values.single().bookingCrewId).isEqualTo(f.b.id)
        assertThat(visibleGuest.maskedPhone).isNull(); assertThat(visibleGuest.phoneVerifiedAt).isNull()
        assertThat(matrix.getMatrix(f.managerB.id!!, f.b.id!!, stay, stay).guests.single().maskedPhone).isNotNull()
    }

    @Test fun disconnectChecksCasCancelsThroughDayPathPromotesRemainingCrewAndPreservesCompletedAndPaidHistory() {
        val f = fixture(1)
        service.updateCrewLink(f.managerA.id!!, f.houseId, f.b.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(guaranteedCapacity = 1))
        val quotaWaiter = booking.reserveMember(f.managerA.id!!, f.a.id!!, stay.plusDays(2), 1)
        assertThat(quotaWaiter.status).isEqualTo(ReservationStatus.WAITING)
        val b = booking.reserveMember(f.managerB.id!!, f.b.id!!, stay, 1)
        val a = booking.reserveMember(f.managerA.id!!, f.a.id!!, stay, 1)
        val bWaiterAccount = member(f.b)
        val bWaiter = booking.reserveMember(bWaiterAccount.id!!, f.b.id!!, stay, 1)
        val paid = booking.reserveMember(f.managerB.id!!, f.b.id!!, stay.plusDays(1), 1)
        val completedId = TransactionTemplate(transactions).execute {
            val day = days.saveAndFlush(ReservationDay(seasonHouse = houses.findById(f.houseId).orElseThrow(), reservationDate = today))
            bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = f.b, requestedByAccount = f.managerB, participantAccount = f.managerB, status = ReservationStatus.CONFIRMED, stayCompleted = true)).id!!
        }!!
        charges.saveAndFlush(StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = bookings.getReferenceById(b.reservationId!!), amountKrw = 10000))
        val paidCharge = charges.saveAndFlush(StayCharge(chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = bookings.getReferenceById(paid.reservationId!!), amountKrw = 20000, paymentStatus = StayChargeStatus.PAID))
        val version = service.getHouse(f.managerA.id!!, f.houseId).version
        val url = "/api/season-houses/${f.houseId}/crews/${f.b.id}"
        mvc.perform(delete(url).param("cancelFutureBookings", "true").param("expectedVersion", (version - 1).toString()).header("Authorization", token(f.managerA)))
            .andExpect(status().isConflict).andExpect(jsonPath("$.data.errorCode").value("VERSION_CONFLICT"))
        mvc.perform(delete(url).param("expectedVersion", version.toString()).header("Authorization", token(f.managerA)))
            .andExpect(status().isConflict).andExpect(jsonPath("$.data.errorCode").value("UPCOMING_BOOKINGS_EXIST"))
        mvc.perform(delete(url).param("cancelFutureBookings", "true").param("expectedVersion", version.toString()).header("Authorization", token(f.managerA)))
            .andExpect(status().isOk)
        assertThat(bookings.findById(a.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        for (id in listOf(b.reservationId!!, bWaiter.reservationId!!, paid.reservationId!!)) assertThat(bookings.findById(id).orElseThrow().status).isEqualTo(ReservationStatus.CANCELED)
        val completed = bookings.findById(completedId).orElseThrow()
        assertThat(completed.status).isEqualTo(ReservationStatus.CONFIRMED); assertThat(completed.stayCompleted).isTrue()
        assertThat(charges.findByReservationId(b.reservationId!!)).isEmpty()
        assertThat(charges.findById(paidCharge.id!!).orElseThrow().paymentStatus).isEqualTo(StayChargeStatus.PAID)
        assertThat(jobs.existsByReservationIdAndType(a.reservationId!!, "RESERVATION_PROMOTED")).isTrue()
        assertThat(bookings.findById(quotaWaiter.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(jobs.existsByReservationIdAndType(quotaWaiter.reservationId!!, "RESERVATION_PROMOTED")).isTrue()
    }

    @Test fun guestWaitlistNeedsExplicitOverrideForGuestLimitEvenWhenWholeHouseHasSpace() {
        val f = fixture(4)
        service.updateHousePolicy(f.managerA.id!!, f.houseId, SeasonHouseService.UpdateHousePolicyCommand(guestDailyCapacity = 1))
        booking.reserveGuest(f.managerA.id!!, f.a.id!!, stay, guest().id!!, 1)
        val waiting = booking.reserveGuest(f.managerB.id!!, f.b.id!!, stay, guest().id!!, 1)
        assertThat(waiting.status).isEqualTo(ReservationStatus.WAITING)
        val url = "/api/crews/${f.a.id}/season-house/reservations/${waiting.reservationId}/waitlist-approval"
        mvc.perform(post(url).header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON).content("""{"allowCapacityOverride":false}"""))
            .andExpect(status().isConflict).andExpect(jsonPath("$.data.errorCode").value("CAPACITY_OVERRIDE_REQUIRED"))
        assertThat(bookings.findById(waiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.WAITING)
        mvc.perform(post(url).header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON).content("""{"allowCapacityOverride":true}"""))
            .andExpect(status().isOk)
        assertThat(bookings.findById(waiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
    }

    @Test fun legacyCrewUpdateRejectsEveryHousePolicyFieldBeforeMutatingCrewOrSharedHouse() {
        val f = fixture(4)
        val before = service.getHouse(f.managerA.id!!, f.houseId)
        for (field in listOf("\"dailyCapacity\":1", "\"isCapacityLimited\":false", "\"reservationAlwaysOpen\":true", "\"reservationWindowDays\":1", "\"seasonHouseGuestEnabled\":false", "\"teachingEnabled\":true")) {
            mvc.perform(patch("/api/crews/${f.a.id}/info").header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON)
                .content("""{"crewName":"우회 변경",$field}"""))
                .andExpect(status().isBadRequest)
        }
        val after = service.getHouse(f.managerA.id!!, f.houseId)
        assertThat(after.version).isEqualTo(before.version); assertThat(after.dailyCapacity).isEqualTo(4)
        assertThat(crews.findById(f.a.id!!).orElseThrow().name).isEqualTo(f.a.name)
        mvc.perform(patch("/api/crews/${f.a.id}/info").header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON).content("""{"crewName":"정상 변경"}"""))
            .andExpect(status().isOk)
    }

    @Test fun inactiveHouseOrInvitingCrewCannotIssueOrRedeemInvitation() {
        val a = crew(); val b = crew(); val managerA = member(a, true); val managerB = member(b, true)
        val houseId = service.requireActiveLinkForCrew(a.id!!).seasonHouse.id!!
        val invite = invitation.create(managerA.id!!, houseId)
        service.updateHousePolicy(managerA.id!!, houseId, SeasonHouseService.UpdateHousePolicyCommand(active = false))
        assertThatThrownBy { invitation.accept(managerB.id!!, invite.token, replaceEmptyExisting = true) }.isInstanceOf(SeasonHouseConflictException::class.java)
        assertThatThrownBy { invitation.create(managerA.id!!, houseId) }.isInstanceOf(SeasonHouseConflictException::class.java)
        service.updateHousePolicy(managerA.id!!, houseId, SeasonHouseService.UpdateHousePolicyCommand(active = true))
        val source = crews.findById(a.id!!).orElseThrow(); source.status = CrewStatus.INACTIVE; crews.saveAndFlush(source)
        assertThatThrownBy { invitation.previewPublic(invite.token) }.isInstanceOf(SeasonHouseConflictException::class.java)
    }
    @Test fun kotlinSupportPreservesPublishedBooleanResponseKeys() {
        val f = fixture()
        mvc.perform(get("/api/users/me").header("Authorization", token(f.managerA)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.registered").isBoolean)
            .andExpect(jsonPath("$.data.isRegistered").doesNotExist())
        mvc.perform(get("/api/crews/${f.a.id}").header("Authorization", token(f.managerA)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.capacityLimited").value(true))
            .andExpect(jsonPath("$.data.isCapacityLimited").doesNotExist())
    }

    @Test fun omittedClearDisplayLabelUsesDefaultFalseAndPreservesTheExistingLabel() {
        val f = fixture()
        service.updateCrewLink(f.managerA.id!!, f.houseId, f.a.id!!,
            SeasonHouseService.UpdateHouseCrewLinkCommand(displayLabel = "기존표시"))
        val version = service.getHouse(f.managerA.id!!, f.houseId).version

        mvc.perform(put("/api/season-houses/${f.houseId}/crews/${f.a.id}")
            .header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"expectedVersion":$version,"guaranteedCapacity":1}"""))
            .andExpect(status().isOk)
        val saved = service.getHouse(f.managerA.id!!, f.houseId).crews.single { it.crewId == f.a.id }
        assertThat(saved.displayLabel).isEqualTo("기존표시")
        assertThat(saved.guaranteedCapacity).isEqualTo(1)
    }

    @Test fun currentWebPayloadsSaveOwnAndPartnerSettingsWithoutWeakeningLocalOptionPermissions() {
        val f = fixture()
        for (crew in listOf(f.a, f.b)) {
            val version = service.getHouse(f.managerA.id!!, f.houseId).version
            val localOptions = if (crew.id == f.a.id)
                ""","teachingEnabled":true,"guestEnabled":false,"guestApprovalMode":"INVITE_REQUIRED","guestPerNightFeeKrw":12300"""
            else ""
            mvc.perform(put("/api/season-houses/${f.houseId}/crews/${crew.id}")
                .header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON)
                .content("""{"expectedVersion":$version,"guaranteedCapacity":1,"displayLabel":"표시","clearDisplayLabel":false,"badgeColor":"EMERALD"$localOptions}"""))
                .andExpect(status().isOk)
        }
        val own = service.getHouse(f.managerA.id!!, f.houseId).crews.single { it.crewId == f.a.id }
        assertThat(own.teachingEnabled).isTrue()
        assertThat(own.guestEnabled).isFalse()
        assertThat(own.guestPerNightFeeKrw).isEqualTo(12300)
        val version = service.getHouse(f.managerA.id!!, f.houseId).version
        mvc.perform(put("/api/season-houses/${f.houseId}/crews/${f.b.id}")
            .header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"expectedVersion":$version,"clearDisplayLabel":false,"guestEnabled":false}"""))
            .andExpect(status().isForbidden)
    }

    @Test fun unreadableBodiesReturnSafeJsonErrorsAndDoNotChangeSettings() {
        val f = fixture()
        val before = service.getHouse(f.managerA.id!!, f.houseId)
        for (body in listOf("""{"guaranteedCapacity":}""", """{"clearDisplayLabel":"invalid"}""", """{"clearDisplayLabel":null}""")) {
            mvc.perform(put("/api/season-houses/${f.houseId}/crews/${f.a.id}")
                .header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Invalid request body"))
        }
        // Kotlin's required constructor parameters must stay required, even when defaults are supported.
        mvc.perform(post("/api/crews/${f.a.id}/season-house")
            .header("Authorization", token(f.managerA)).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Invalid request body"))
        val after = service.getHouse(f.managerA.id!!, f.houseId)
        assertThat(after.version).isEqualTo(before.version)
        assertThat(after.crews.single { it.crewId == f.a.id }).isEqualTo(before.crews.single { it.crewId == f.a.id })
    }

    @Test fun simultaneousInvitationsForOneCrewReturnConflictRatherThanDatabase500() {
        val sourceA = crew(); val sourceB = crew()
        val ownerA = member(sourceA, true); val ownerB = member(sourceB, true)
        val houseA = service.requireActiveLinkForCrew(sourceA.id!!).seasonHouse.id!!
        val houseB = service.requireActiveLinkForCrew(sourceB.id!!).seasonHouse.id!!
        val target = crews.saveAndFlush(CoreCrew(name = "Target ${UUID.randomUUID().toString().take(8)}", status = CrewStatus.ACTIVE, crewPin = "1234", crewPinHash = "test", createDefaultSeasonHouse = false))
        val manager = member(target, true)
        val tokens = listOf(invitation.create(ownerA.id!!, houseA).token, invitation.create(ownerB.id!!, houseB).token)
        val authorization = token(manager)
        val start = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val requests = tokens.map { inviteToken -> executor.submit<Pair<Int, String>> {
                start.await()
                val result = mvc.perform(post("/api/season-house-invitations/$inviteToken/accept").header("Authorization", authorization)
                    .contentType(MediaType.APPLICATION_JSON).content("""{"replaceEmptyExisting":false}"""))
                    .andReturn()
                val response = result.response
                response.status to "${response.contentAsString} error=${response.errorMessage} exception=${result.resolvedException}"
            } }
            start.countDown()
            val results = requests.map { it.get(20, java.util.concurrent.TimeUnit.SECONDS) }
            assertThat(results.map { it.first }).describedAs(results.map { it.second }.joinToString()).containsExactlyInAnyOrder(200, 409)
        } finally { executor.shutdownNow() }
    }

}
