package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.application.GuestInvitationService
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitationTargetType
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.GuestInvitationRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.support.concurrentRequests
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.AfterEach
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import org.mockito.kotlin.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest(properties = ["boardbuddy.feature-flags.environment=staging", "boardbuddy.background-jobs.enabled=false", "boardbuddy.auth.phone-verification.min-request-interval-seconds=0", "boardbuddy.admission.concurrent=1"])
@AutoConfigureMockMvc
class SeasonGuestSelfBookingIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("season_guest_self_booking")
        private val sequence = AtomicInteger(1000)
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var members: CrewMembershipRepository
    @Autowired lateinit var houses: SeasonHouseRepository
    @Autowired lateinit var links: SeasonHouseCrewRepository
    @Autowired lateinit var invitations: GuestInvitationService
    @Autowired lateinit var invitationRows: GuestInvitationRepository
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var flags: FeatureFlags
    @AfterEach fun resetFlag() {
        jdbc.update("DELETE FROM feature_flags WHERE flag_key='season-guest-self-booking'")
        flags.cache.expire()
    }
    private fun setSelfBooking(enabled: Boolean) {
        jdbc.update("INSERT INTO feature_flags (flag_key,enabled) VALUES ('season-guest-self-booking',?) ON DUPLICATE KEY UPDATE enabled=?", enabled, enabled)
        flags.cache.expire()
    }
    @MockitoSpyBean lateinit var bookingService: ReservationBookingService
    @MockitoBean lateinit var sms: PhoneVerificationSender
    data class Fixture(val member: Account, val crew: CoreCrew, val house: SeasonHouse, val token: String, val invitationId: String)
    data class Otp(val id: String, val code: String, val phone: String)
    private val date get() = LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(2)
    private fun fixture(approval: GuestApprovalMode = GuestApprovalMode.INVITE_REQUIRED): Fixture {
        val member = accounts.save(Account(status = AccountStatus.ACTIVE))
        profiles.save(AccountProfile(account = member, displayName = "Sponsor", gender = ProfileGender.MALE))
        val crew = crews.save(CoreCrew(name = "Self-booking " + sequence.incrementAndGet(), status = CrewStatus.ACTIVE, seasonHouseActive = true, dailyCapacity = 1, reservationPeriodLimitDays = 30, crewPinHash = "hash", crewPin = "1234"))
        members.save(CrewMembership(crew = crew, account = member, role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
        val link = links.findByCrewIdAndStatus(crew.id!!, SeasonHouseCrewStatus.ACTIVE).orElseThrow()
        val house = link.seasonHouse
        jdbc.update("UPDATE season_house_crews SET guest_approval_mode=?, guest_per_night_fee_krw=15000 WHERE id=?", approval.name, link.id)
        val invitation = invitations.create(member.id!!, GuestInvitationTargetType.SEASON, crew.id, null, 72)
        return Fixture(member, crew, house, invitation.token, invitation.invitation.id)
    }
    private fun request(path: String, body: Any) = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
    private fun data(path: String, body: Any): JsonNode = json.readTree(request(path, body).andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")).andReturn().response.contentAsString).path("data")
    private fun otp(f: Fixture, phone: String = "0108000" + sequence.incrementAndGet()): Otp {
        val start = data("/api/public/season-guests/phone", mapOf("token" to f.token, "phoneNumber" to phone, "privacyConsent" to true))
        val numbers = argumentCaptor<String>(); val codes = argumentCaptor<String>()
        verify(sms, atLeastOnce()).sendVerificationCode(numbers.capture(), codes.capture())
        return Otp(start.path("challengeId").stringValue(), codes.lastValue, phone)
    }
    private fun confirm(f: Fixture, otp: Otp) = mapOf("token" to f.token, "challengeId" to otp.id, "code" to otp.code, "name" to "Guest", "privacyConsent" to true)
    private fun verify(f: Fixture, otp: Otp = otp(f)) = data("/api/public/season-guests/phone/confirm", confirm(f, otp)).path("bookingToken").stringValue()
    private fun reserve(proof: String, days: List<LocalDate> = listOf(date)) = data("/api/public/season-guests/reservations", mapOf("bookingToken" to proof, "dates" to days, "stayPolicyVersion" to 1))

    @Test fun proxyAdmissionFollowsTheReleaseFlagAndAllowsQueueCleanup() {
        val f = fixture()
        verify(f)
        val guestId = invitationRows.findById(f.invitationId).orElseThrow().verifiedGuest!!.id!!
        fun admission(action: String) = mvc.perform(post("/api/crews/${f.crew.id}/reservations/admission")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(f.member.id!!)}")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("guestId" to guestId, "date" to date, "action" to action))))
        admission("JOIN").andExpect(status().isForbidden)
        setSelfBooking(false)
        admission("JOIN").andExpect(status().isOk)
        setSelfBooking(true)
        admission("LEAVE").andExpect(status().isOk)
    }

    @Test fun invitationQuotaExpiresAfterOneApplicationDay() {
        val f = fixture()
        repeat(20) { otp(f) }
        val body = mapOf("token" to f.token, "phoneNumber" to "01081115555", "privacyConsent" to true)
        request("/api/public/season-guests/phone", body).andExpect(status().isBadRequest)
        jdbc.update("UPDATE phone_verification_challenges SET created_at = DATE_SUB(created_at, INTERVAL 25 HOUR) WHERE guest_invitation_id=?", f.invitationId)
        request("/api/public/season-guests/phone", body).andExpect(status().isOk)
    }

    @Test fun releaseOffPreservesLegacyRedemptionAndBlocksGuestSessions() {
        val f = fixture(); val proof = verify(f)
        setSelfBooking(false)
        request("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to proof)).andExpect(status().isNotFound)
        request("/api/public/season-guests/phone", mapOf("token" to f.token, "phoneNumber" to "01081113333", "privacyConsent" to true)).andExpect(status().isNotFound)
        val next = invitations.create(f.member.id!!, GuestInvitationTargetType.SEASON, f.crew.id, null, 72)
        mvc.perform(post("/api/guest-invitations/redeem").header("Authorization", "Bearer ${jwt.generateAccessToken(f.member.id!!)}")
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("token" to next.token))))
            .andExpect(status().isOk)
        assertThat(invitationRows.findById(next.invitation.id).orElseThrow().usedBy!!.id).isEqualTo(f.member.id)
        val guestId = invitationRows.findById(f.invitationId).orElseThrow().verifiedGuest!!.id
        mvc.perform(post("/api/crews/${f.crew.id}/reservations").header("Authorization", "Bearer ${jwt.generateAccessToken(f.member.id!!)}")
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("dates" to listOf(date), "guestId" to guestId, "stayPolicyVersion" to 1))))
            .andExpect(status().isCreated).andExpect(jsonPath("$.data.results[0].success").value(true))

        // Roll forward without changing the existing proof or booking state.
        setSelfBooking(true)
        data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to proof))
    }

    @Test fun guestAgreesToProvisionSeparatelyAndPartnerCrewsAreNamed() {
        val f = fixture()
        val partner = crews.save(CoreCrew(name = "Partner " + sequence.incrementAndGet(), status = CrewStatus.ACTIVE, crewPinHash = "hash", crewPin = "1234"))
        jdbc.update("UPDATE season_house_crews SET season_house_id=? WHERE crew_id=?", f.house.id, partner.id)
        val preview = data("/api/public/guest-invitations/preview", mapOf("token" to f.token))
        assertThat(preview.path("partnerCrewNames").size()).isEqualTo(1)
        assertThat(preview.path("partnerCrewNames").get(0).stringValue()).isEqualTo(partner.name)

        val otp = otp(f)
        val v2 = confirm(f, otp) + ("privacyVersion" to 2)
        request("/api/public/season-guests/phone/confirm", v2).andExpect(status().isBadRequest)
        request("/api/public/season-guests/phone/confirm", v2 + mapOf("privacyVersion" to 3, "thirdPartyConsent" to true)).andExpect(status().isBadRequest)
        data("/api/public/season-guests/phone/confirm", v2 + ("thirdPartyConsent" to true))
        val invitation = invitationRows.findById(f.invitationId).orElseThrow()
        assertThat(invitation.privacyVersion).isEqualTo(2)
        assertThat(invitation.privacyAgreedAt).isNotNull()
    }

    @Test fun anonymousGuestVerifiesSelectsDatesAndReplaysWithoutCreatingDuplicates() {
        val f = fixture()
        data("/api/public/guest-invitations/preview", mapOf("token" to f.token)).also {
            assertThat(it.path("crewName").stringValue()).isEqualTo(f.crew.name)
            assertThat(it.toString()).doesNotContain("phoneNumber", "guestId", "requestedByAccountId")
            assertThat(it.path("partnerCrewNames").size()).isZero()
        }
        val otp = otp(f)
        request("/api/public/season-guests/phone/confirm", confirm(f, otp) + ("privacyConsent" to false)).andExpect(status().isBadRequest)
        val proof = verify(f, otp)
        val days = data("/api/public/season-guests/availability", mapOf("bookingToken" to proof, "from" to date, "to" to date.plusDays(1)))
        assertThat(days.size()).isEqualTo(2)
        assertThat(days.toString()).doesNotContain("reservations", "phoneNumber", "participant")
        request("/api/public/season-guests/reservations", mapOf("bookingToken" to proof, "dates" to listOf(date))).andExpect(status().isBadRequest)
        val first = reserve(proof, listOf(date, date.plusDays(1), date))
        assertThat(first.size()).isEqualTo(2)
        assertThat(first[0].path("status").stringValue()).isEqualTo("CONFIRMED")
        val replay = reserve(proof)
        assertThat(replay[0].path("reservationCode").stringValue()).isEqualTo(first[0].path("reservationCode").stringValue())
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservations WHERE guest_invitation_id = ?", Long::class.java, f.invitationId)).isEqualTo(2)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stay_charges sc JOIN reservations r ON r.id=sc.reservation_id WHERE r.guest_invitation_id=? AND sc.amount_krw=15000", Long::class.java, f.invitationId)).isEqualTo(2)
        val own = data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to proof))
        assertThat(own.size()).isEqualTo(2)
        assertThat(own.toString()).doesNotContain("guestId", "phone", "account", "managerMemo")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE crew_id=?", Long::class.java, f.crew.id)).isEqualTo(1)
    }

    @Test fun proofsCannotBeSubstitutedAndWrongOtpAttemptsPersist() {
        val f = fixture(); val other = fixture(); val otp = otp(f)
        request("/api/public/season-guests/phone/confirm", confirm(other, otp)).andExpect(status().isForbidden)
        request("/api/public/season-guests/phone/confirm", confirm(f, otp) + ("code" to "invalid")).andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM phone_verification_challenges WHERE id=?", Int::class.java, otp.id)).isEqualTo(1)
        val proof = verify(f, otp)
        val otherProof = verify(other)
        assertThat(data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to otherProof)).size()).isZero()
        request("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to f.token)).andExpect(status().isForbidden)
        request("/api/public/season-guests/phone/confirm", confirm(f, otp)).andExpect(status().isBadRequest)
        reserve(proof)
        assertThat(data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to otherProof)).size()).isZero()
    }

    @Test fun samePhoneCanResumeButNewPhoneAndOldProofCannotTakeOver() {
        val f = fixture(); val otp = otp(f); val first = verify(f, otp); reserve(first)
        request("/api/public/season-guests/phone", mapOf("token" to f.token, "phoneNumber" to "01089999999", "privacyConsent" to true)).andExpect(status().isBadRequest)
        val resumed = verify(f, otp(f, otp.phone))
        request("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to first)).andExpect(status().isForbidden)
        assertThat(data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to resumed)).size()).isEqualTo(1)
        request("/api/guest-invitations/redeem", mapOf("token" to f.token)).andExpect(status().isUnauthorized)
        mvc.perform(post("/api/crews/${f.crew.id}/reservations").header("Authorization", "Bearer ${jwt.generateAccessToken(f.member.id)}")
            .contentType(MediaType.APPLICATION_JSON).content("""{"dates":["$date"],"guestId":1,"stayPolicyVersion":1}"""))
            .andExpect(status().isForbidden)
    }

    @Test fun revokedExpiredAndDisabledInvitationsInvalidateExistingProofs() {
        val revoked = fixture(); val proof = verify(revoked)
        invitations.revoke(revoked.member.id!!, revoked.invitationId)
        assertThat(invitations.listMine(revoked.member.id!!, GuestInvitationTargetType.SEASON, revoked.crew.id, null).single().status).isEqualTo("REVOKED")
        request("/api/public/season-guests/reservations", mapOf("bookingToken" to proof, "dates" to listOf(date), "stayPolicyVersion" to 1)).andExpect(status().isNotFound)
        val expired = fixture(); val old = verify(expired)
        jdbc.update("UPDATE guest_invitations SET booking_token_expires_at=? WHERE id=?", LocalDateTime.now().minusDays(1), expired.invitationId)
        request("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to old)).andExpect(status().isForbidden)
        val disabled = fixture(); val disabledProof = verify(disabled)
        jdbc.update("UPDATE season_house_crews SET guest_enabled=0 WHERE crew_id=?", disabled.crew.id)
        request("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to disabledProof)).andExpect(status().isNotFound)
    }

    @Test fun anOlderLiveLinkStaysListedBehindNewerHistory() {
        val f = fixture()
        jdbc.update("UPDATE guest_invitations SET created_at=? WHERE id=?", LocalDateTime.now().minusDays(1), f.invitationId)
        repeat(20) { invitations.revoke(f.member.id!!, invitations.create(f.member.id!!, GuestInvitationTargetType.SEASON, f.crew.id, null, 24).invitation.id) }
        val listed = invitations.listMine(f.member.id!!, GuestInvitationTargetType.SEASON, f.crew.id, null)
        assertThat(listed).hasSize(21)
        assertThat(listed.last().id).isEqualTo(f.invitationId)
        assertThat(listed.last().status).isEqualTo("AVAILABLE")
    }

    @Test fun independentInvitationsCanConcurrentlyConfirmOneNewPhone() {
        val first = fixture()
        val second = fixture()
        val a = otp(first)
        val b = otp(second, a.phone)
        val results = concurrentRequests(listOf(first to a, second to b).map { (f, code) ->
            { request("/api/public/season-guests/phone/confirm", confirm(f, code)).andReturn().response }
        })
        assertThat(results.map { it.status }).containsExactly(200, 200)
        val proofs = results.map { json.readTree(it.contentAsString).path("data").path("bookingToken").stringValue() }
        assertThat(proofs.distinct()).hasSize(2)
        val ids = listOf(first, second).map { invitationRows.findById(it.invitationId).orElseThrow().verifiedGuest!!.id!! }
        assertThat(ids.distinct()).hasSize(1)
        proofs.forEach { data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to it)) }
    }

    @Test fun concurrentProofConfirmationAndBookingProduceOneIdentityAndOneStay() {
        val f = fixture(); val otp = otp(f)
        val confirmations = concurrentRequests(List(2) { { request("/api/public/season-guests/phone/confirm", confirm(f, otp)).andReturn().response } })
        assertThat(confirmations.map { it.status }).containsExactlyInAnyOrder(200, 400)
        val proof = json.readTree(confirmations.single { it.status == 200 }.contentAsString).path("data").path("bookingToken").stringValue()
        val responses = concurrentRequests(List(8) { { request("/api/public/season-guests/reservations", mapOf("bookingToken" to proof, "dates" to listOf(date), "stayPolicyVersion" to 1)).andReturn().response } })
        assertThat(responses.map { it.status }).containsOnly(200)
        assertThat(responses.map { json.readTree(it.contentAsString).path("data")[0].path("reservationCode").stringValue() }.distinct()).hasSize(1)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservations WHERE guest_invitation_id=?", Long::class.java, f.invitationId)).isEqualTo(1)
    }

    @Test fun guestCapacityWaitlistAndManagerApprovalArePreserved() {
        val f = fixture(); reserve(verify(f))
        val secondInvite = invitations.create(f.member.id!!, GuestInvitationTargetType.SEASON, f.crew.id, null, 72)
        val second = f.copy(token = secondInvite.token, invitationId = secondInvite.invitation.id)
        assertThat(reserve(verify(second))[0].path("status").stringValue()).isEqualTo("WAITING")
        val approval = fixture(GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL)
        assertThat(reserve(verify(approval))[0].path("status").stringValue()).isEqualTo("PENDING_APPROVAL")
    }
    @Test fun admissionTicketsAreScopedToTheVerifiedGuest() {
        val f = fixture(); val proof = verify(f)
        val ticket = data("/api/public/season-guests/admission", mapOf("bookingToken" to proof, "date" to date)).path("ticket").stringValue()
        val next = invitations.create(f.member.id!!, GuestInvitationTargetType.SEASON, f.crew.id, null, 72)
        val otherProof = verify(f.copy(token = next.token, invitationId = next.invitation.id))
        mvc.perform(post("/api/public/season-guests/reservations").header("X-Admission-Ticket", ticket)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("bookingToken" to otherProof, "dates" to listOf(date), "stayPolicyVersion" to 1))))
            .andExpect(status().isTooManyRequests)
        mvc.perform(post("/api/public/season-guests/reservations").header("X-Admission-Ticket", ticket)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("bookingToken" to proof, "dates" to listOf(date), "stayPolicyVersion" to 1))))
            .andExpect(status().isOk).andExpect(jsonPath("$.data[0].success").value(true))
    }

    @Test fun phoneConsentAndSmsFailureStillRespectTheReservedQuota() {
        val f = fixture()
        request("/api/public/season-guests/phone", mapOf("token" to f.token, "phoneNumber" to "01081112222")).andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM phone_verification_challenges WHERE guest_invitation_id=?", Long::class.java, f.invitationId)).isZero()
        doThrow(IllegalStateException("Synthetic SMS failure")).whenever(sms).sendVerificationCode(eq("+821081112222"), any())
        request("/api/public/season-guests/phone", mapOf("token" to f.token, "phoneNumber" to "01081112222", "privacyConsent" to true)).andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM phone_verification_challenges WHERE guest_invitation_id=?", Long::class.java, f.invitationId)).isEqualTo(1)
    }

    @Test fun guestSelfBookingHonorsTheHousesSharedBookingDeadline() {
        val f = fixture(); val proof = verify(f)
        jdbc.update("UPDATE season_houses SET cancel_cutoff_mode='BOOKING_PERIOD', cancel_cutoff_day_of_week='FRIDAY', cancel_cutoff_time_kst='00:00' WHERE id=?", f.house.id)
        val result = reserve(proof)
        assertThat(result[0].path("success").asBoolean()).isFalse()
        assertThat(result[0].path("message").stringValue()).contains("신청·취소 가능 기간")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservations WHERE guest_invitation_id=?", Long::class.java, f.invitationId)).isZero()
    }

    @Test fun expiryBetweenDatesReturnsCommittedReceiptsAndDoesNotBookRemainingDates() {
        val f = fixture(); val initialOtp = otp(f); val proof = verify(f, initialOtp)
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            jdbc.update("UPDATE guest_invitations SET booking_token_expires_at=? WHERE id=?", LocalDateTime.now().minusDays(1), f.invitationId)
            result
        }.whenever(bookingService).reserveSelfGuest(eq(proof), eq(date), eq(1))
        val results = reserve(proof, listOf(date, date.plusDays(1), date.plusDays(2)))
        assertThat(results.size()).isEqualTo(3)
        assertThat(results[0].path("success").asBoolean()).isTrue()
        assertThat(results[0].path("reservationCode").stringValue()).isNotBlank()
        for (i in 1..2) {
            assertThat(results[i].path("success").asBoolean()).isFalse()
            assertThat(results[i].path("verificationRequired").asBoolean()).isTrue()
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservations WHERE guest_invitation_id=?", Long::class.java, f.invitationId)).isEqualTo(1)
        // A request whose credential has already expired still fails before admission or any write.
        request("/api/public/season-guests/reservations", mapOf("bookingToken" to proof, "dates" to listOf(date.plusDays(3)), "stayPolicyVersion" to 1)).andExpect(status().isForbidden)
        val renewed = verify(f, otp(f, initialOtp.phone))
        assertThat(data("/api/public/season-guests/reservations/lookup", mapOf("bookingToken" to renewed)).size()).isEqualTo(1)
    }

    @Test fun verificationCannotRenameAnExistingGuestOrAnotherCrewsHistory() {
        val first = fixture(); val firstOtp = otp(first); val proof = verify(first, firstOtp)
        reserve(proof)
        val originalGuest = invitationRows.findById(first.invitationId).orElseThrow().verifiedGuest!!
        val otherCrew = fixture()
        val otherOtp = otp(otherCrew, firstOtp.phone)
        val result = data("/api/public/season-guests/phone/confirm", confirm(otherCrew, otherOtp) + ("name" to "Changed name"))
        assertThat(result.path("name").stringValue()).isEqualTo("Guest")
        assertThat(invitationRows.findById(otherCrew.invitationId).orElseThrow().verifiedGuest!!.id).isEqualTo(originalGuest.id)
        assertThat(jdbc.queryForObject("SELECT g.name FROM guests g JOIN reservations r ON r.guest_id=g.id WHERE r.guest_invitation_id=?", String::class.java, first.invitationId)).isEqualTo("Guest")
        val repeated = otp(first, firstOtp.phone)
        assertThat(data("/api/public/season-guests/phone/confirm", confirm(first, repeated) + ("name" to "Another name")).path("name").stringValue()).isEqualTo("Guest")
    }

    @Test fun sameVerifiedPhoneCannotGainMultipleQueuePlacesThroughDifferentInvitations() {
        val f = fixture(); val otp = otp(f); val first = verify(f, otp)
        val admitted = data("/api/public/season-guests/admission", mapOf("bookingToken" to first, "date" to date))
        assertThat(admitted.path("status").stringValue()).isEqualTo("ADMITTED")
        val next = invitations.create(f.member.id!!, GuestInvitationTargetType.SEASON, f.crew.id, null, 72)
        val secondFixture = f.copy(token = next.token, invitationId = next.invitation.id)
        val second = verify(secondFixture, otp(secondFixture, otp.phone))
        val samePlace = data("/api/public/season-guests/admission", mapOf("bookingToken" to second, "date" to date))
        assertThat(samePlace.path("status").stringValue()).isEqualTo("ADMITTED") // concurrent=1: a second identity would be WAITING.
        assertThat(samePlace.path("sequence").asLong()).isEqualTo(admitted.path("sequence").asLong())
    }

}
