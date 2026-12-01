package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.domain.SignupPolicy
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPolicyRepository
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.application.EventGuestVerificationService
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplicationStateId
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestLinkId
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationStateRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestPhoneChallengeRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestPhoneRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.features.event-guest-verification-enabled=true", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
@Import(EventApiIntegrationTest.ScenarioClockConfiguration::class)
class EventGuestVerificationIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("event_guest_verification")
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired private lateinit var signupPolicies: SignupPolicyRepository
    @Autowired private lateinit var mvc: MockMvc
    @Autowired private lateinit var json: ObjectMapper
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var crews: CoreCrewRepository
    @Autowired private lateinit var memberships: CrewMembershipRepository
    @Autowired private lateinit var groups: EventOrganizerGroupRepository
    @Autowired private lateinit var events: EventRepository
    @Autowired private lateinit var phones: VerifiedPhoneIdentityRepository
    @Autowired private lateinit var verification: EventGuestVerificationService
    @Autowired private lateinit var challenges: EventGuestPhoneChallengeRepository
    @Autowired private lateinit var guestPhones: EventGuestPhoneRepository
    @Autowired private lateinit var guestLinks: EventGuestLinkRepository
    @Autowired private lateinit var guestApplications: EventGuestApplicationRepository
    @Autowired private lateinit var guestStates: EventGuestApplicationStateRepository
    @Autowired private lateinit var jwt: FoundationJwtService
    @Autowired private lateinit var clock: EventApiIntegrationTest.ScenarioClock
    @MockitoBean private lateinit var sender: PhoneVerificationSender

    @BeforeEach
    fun resetClock() {
        clock.reset()
        signupPolicies.deleteAll()
    }

    @Test
    fun onlyManagersIssueLinksAndSignedOutPreviewRespectsEligibilityAndOpening() {
        val admin = account(admin = true)
        val member = account()
        val event = event(admin, approval = true, applicationStartsAt = LocalDateTime.now(clock).plusMinutes(3))
        val base = dashboard(event)
        mvc.perform(get(base)).andExpect(status().isUnauthorized)
        mvc.perform(post("$base/link").header("Authorization", bearer(member))).andExpect(status().isForbidden)
        mvc.perform(get(base).header("Authorization", bearer(admin)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.linkActive").value(false))
        val link = issue(admin, event)
        preview(link).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.registration").value("UPCOMING"))
        start(link, "010-0000-0001").andExpect(status().isBadRequest)
        verifyNoInteractions(sender)

        clock.advance(Duration.ofMinutes(3))
        preview(link).andExpect(status().isOk).andExpect(jsonPath("$.data.registration").value("OPEN"))
        event.visibilityType = VisibilityType.CREW_LIMITED
        events.saveAndFlush(event)
        preview(link).andExpect(status().isNotFound)
        start(link, "010-0000-0001").andExpect(status().isBadRequest)
        verifyNoInteractions(sender)
    }

    @Test
    fun challengeIsBoundToTheCurrentLinkAndCodeCanBeConfirmedOnce() {
        val admin = account(admin = true)
        val event = event(admin)
        val link = issue(admin, event)
        val otherLink = issue(admin, event(admin))
        val sent = captureSms()
        val challenge = field(start(link, "010-0000-0002")
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")), "challengeId")
        assertThat(sent.single().first).isEqualTo("+821000000002")
        val code = sent.single().second
        confirm(otherLink, challenge, code).andExpect(status().isBadRequest)
        val proof = field(confirm(link, challenge, code).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store")), "proofToken")
        val row = challenges.findById(challenge).orElseThrow()
        assertThat(row.phoneFingerprint).hasSize(64).doesNotContain("01000000002")
        assertThat(row.codeHash).isNull()
        assertThat(row.proofHash).hasSize(64).isNotEqualTo(proof)
        confirm(link, challenge, code).andExpect(status().isBadRequest)

        val rotated = issue(admin, event)
        preview(link).andExpect(status().isNotFound)
        confirm(rotated, challenge, code).andExpect(status().isBadRequest)
        mvc.perform(delete("${dashboard(event)}/link").header("Authorization", bearer(admin)))
            .andExpect(status().isNoContent)
        preview(rotated).andExpect(status().isNotFound)
    }

    @Test
    fun cooldownResendExpiryAndAttemptLimitEnforceVerificationBoundaries() {
        val admin = account(admin = true)
        val link = issue(admin, event(admin))
        val sent = captureSms()
        val first = field(start(link, "010-0000-0003").andExpect(status().isOk), "challengeId")
        start(link, "+82 10-0000-0003").andExpect(status().isTooManyRequests)
            .andExpect(header().string("Retry-After", "60"))
        clock.advance(Duration.ofSeconds(60))
        val next = field(start(link, "010-0000-0003").andExpect(status().isOk), "challengeId")
        confirm(link, first, sent.first().second).andExpect(status().isBadRequest)
        repeat(5) { confirm(link, next, "111111").andExpect(status().isBadRequest) }
        confirm(link, next, sent.last().second).andExpect(status().isBadRequest)
        assertThat(challenges.findById(next).orElseThrow().failedAttempts).isEqualTo(5)

        val expiring = field(start(link, "010-0000-0004").andExpect(status().isOk), "challengeId")
        clock.advance(Duration.ofMinutes(5))
        confirm(link, expiring, sent.last().second).andExpect(status().isBadRequest)
    }

    @Test
    fun concurrentEventsShareTheSamePhoneCooldown() {
        val admin = account(admin = true)
        val links = listOf(issue(admin, event(admin)), issue(admin, event(admin)))
        val startTogether = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val attempts = links.map { link ->
                executor.submit<Int> {
                    check(startTogether.await(5, TimeUnit.SECONDS))
                    start(link, "010-0000-0006").andReturn().response.status
                }
            }
            startTogether.countDown()
            val statuses = attempts.map { it.get(10, TimeUnit.SECONDS) }
            assertThat(statuses).containsExactlyInAnyOrder(200, 429)
        }
    }

    @Test
    fun eventsWithCrewQuotasDoNotIssueGuestLinks() {
        val admin = account(admin = true)
        val event = event(admin)
        event.crewMemberLimit = 2
        events.saveAndFlush(event)
        mvc.perform(get(dashboard(event)).header("Authorization", bearer(admin)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.canIssue").value(false))
        mvc.perform(post("${dashboard(event)}/link").header("Authorization", bearer(admin)))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun failedProviderRequestStillCountsAgainstTheCooldown() {
        val admin = account(admin = true)
        val link = issue(admin, event(admin))
        doAnswer { throw PhoneVerificationUnavailableException("Synthetic SMS failure") }
            .`when`(sender).sendVerificationCode(any(), any())
        start(link, "010-0000-0005").andExpect(status().isServiceUnavailable)
        start(link, "010-0000-0005").andExpect(status().isTooManyRequests)
    }

    @ParameterizedTest
    @ValueSource(strings = ["010", "070"])
    fun signedOutApplicationIsIdempotentAndReceiptWorksAfterLinkRevocation(prefix: String) {
        signupPolicies.saveAndFlush(SignupPolicy(phone070Enabled = true))
        val admin = account(admin = true)
        val other = account()
        val event = event(admin)
        val link = field(mvc.perform(post("${dashboard(event)}/link").header("Authorization", bearer(admin))
            .contentType(MediaType.APPLICATION_JSON).content("""{"optionalQuestion":"What game?"}"""))
            .andExpect(status().isOk), "linkToken")
        preview(link).andExpect(jsonPath("$.data.optionalQuestion").value("What game?"))
        val sent = captureSms()
        val phone = "$prefix-0000-0010"
        val proof = applicationProof(link, phone, sent)
        apply(link, proof, "010-0000-0011").andExpect(status().isForbidden)
        apply(link, proof, phone, privacyVersion = 0).andExpect(status().isBadRequest)
        val receipt = field(apply(link, proof, phone, answer = "Co-op").andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("JOINED"))
            .andExpect(jsonPath("$.data.answer").value("Co-op")), "receiptCode")
        signupPolicies.findById(1L).orElseThrow().let {
            it.phone070Enabled = false
            signupPolicies.saveAndFlush(it)
        }
        start(link, "070-0000-0099").andExpect(status().isForbidden)
        apply(link, proof, phone, name = "Unintended retry").andExpect(status().isOk)
            .andExpect(jsonPath("$.data.receiptCode").value(receipt))
            .andExpect(jsonPath("$.data.name").value("Guest Test"))
        val roster = "/api/dashboard/events/${event.id}/guest-applications"
        mvc.perform(get(roster).header("Authorization", bearer(other))).andExpect(status().isForbidden)
        mvc.perform(get(roster).header("Authorization", bearer(admin))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].maskedPhone").value("***-****-0010"))
            .andExpect(jsonPath("$.data[0].phoneNumber").doesNotExist())
        event.status = EventStatus.CLOSED
        events.saveAndFlush(event)
        mvc.perform(delete("${dashboard(event)}/link").header("Authorization", bearer(admin))).andExpect(status().isNoContent)
        preview(link).andExpect(status().isNotFound)
        clock.advance(Duration.ofMinutes(1))
        receiptStart(receipt, "010-0000-0011").andExpect(status().isNotFound)
        val receiptProof = receiptProof(receipt, phone, sent)
        applicationAccess("lookup", receipt, receiptProof).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.name").value("Guest Test"))
        applicationAccess("cancel", receipt, receiptProof).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELLED"))
        applicationAccess("cancel", receipt, receiptProof).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELLED"))

        val guest = guestApplications.findByPublicCode(receipt)!!
        val fingerprint = guest.phoneFingerprint!!
        val submitted = guestStates.findById(EventGuestApplicationStateId(event.id!!, guest.applicationNumber, 1)).orElseThrow()
        val cancelled = guestStates.findById(EventGuestApplicationStateId(event.id!!, guest.applicationNumber, 2)).orElseThrow()
        assertThat(submitted.status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(cancelled.status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(cancelled.changedAt).isAfter(submitted.changedAt)
        assertThat(guestStates.existsById(EventGuestApplicationStateId(event.id!!, guest.applicationNumber, 3))).isFalse()
        assertThat(guestPhones.findById(fingerprint).orElseThrow().lastDigits).isEqualTo("0010")

        clock.advance(Duration.ofDays(32))
        verification.removeOldChallenges()
        assertThat(guestPhones.existsById(fingerprint)).isFalse()
        receiptStart(receipt, phone).andExpect(status().isNotFound)
        mvc.perform(get(roster).header("Authorization", bearer(admin))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].receiptCode").value(receipt))
            .andExpect(jsonPath("$.data[0].name").doesNotExist())
            .andExpect(jsonPath("$.data[0].maskedPhone").doesNotExist())
            .andExpect(jsonPath("$.data[0].answer").doesNotExist())
    }

    @Test
    fun memberAndGuestCannotBothTakeTheLastSeat() {
        val admin = account(admin = true)
        val member = account()
        val event = event(admin, capacity = 1)
        val link = issue(admin, event)
        val phone = "010-0000-0012"
        val proof = applicationProof(link, phone, captureSms())
        val ready = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val guestAttempt = executor.submit<Int> {
                check(ready.await(5, TimeUnit.SECONDS))
                apply(link, proof, phone).andReturn().response.status
            }
            val memberAttempt = executor.submit<Int> {
                check(ready.await(5, TimeUnit.SECONDS))
                mvc.perform(post("/api/events/${event.id}/join").header("Authorization", bearer(member))).andReturn().response.status
            }
            ready.countDown()
            val guest = guestAttempt.get(10, TimeUnit.SECONDS)
            val loggedIn = memberAttempt.get(10, TimeUnit.SECONDS)
            assertThat(guest to loggedIn).isIn(200 to 400, 409 to 201)
        }
        mvc.perform(get("/api/dashboard/events/${event.id}").header("Authorization", bearer(admin)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.joinedCount").value(1))
        mvc.perform(get("/api/dashboard/events/page").header("Authorization", bearer(admin)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[?(@.id == ${event.id})].joinedCount").value(org.hamcrest.Matchers.hasItem(1)))
    }

    @Test
    fun managersApprovePendingGuestsWithSharedCapacityAndDenyDuplicateMemberApplications() {
        val admin = account(admin = true)
        val member = account()
        val event = event(admin, approval = true, capacity = 1)
        val link = issue(admin, event)
        val sent = captureSms()
        val firstPhone = "010-0000-0013"
        val secondPhone = "010-0000-0014"
        phones.saveAndFlush(VerifiedPhoneIdentity(account = member,
            normalizedPhoneNumber = "+821000000013", verifiedAt = LocalDateTime.now(clock)))
        val first = field(apply(link, applicationProof(link, firstPhone, sent), firstPhone)
            .andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("PENDING")), "receiptCode")
        val second = field(apply(link, applicationProof(link, secondPhone, sent), secondPhone)
            .andExpect(status().isOk), "receiptCode")
        mvc.perform(post("/api/events/${event.id}/join").header("Authorization", bearer(member)))
            .andExpect(status().isBadRequest)
        fun update(id: String, target: String) = mvc.perform(patch("/api/dashboard/events/${event.id}/guest-applications/$id")
            .header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("status" to target))))
        update(first, "JOINED").andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("JOINED"))
        update(first, "JOINED").andExpect(status().isOk)
        val application = guestApplications.findByPublicCode(first)!!
        val approvalState = guestStates.findById(EventGuestApplicationStateId(event.id!!, application.applicationNumber, 2)).orElseThrow()
        assertThat(approvalState.status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(approvalState.changedByAccountId).isEqualTo(admin.id)
        assertThat(guestStates.existsById(EventGuestApplicationStateId(event.id!!, application.applicationNumber, 3))).isFalse()
        update(second, "JOINED").andExpect(status().isConflict)
        update(first, "REMOVED").andExpect(status().isOk)
        update(second, "JOINED").andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("JOINED"))
    }

    @Test
    fun invitedCrewManagerCanApproveAGuestOnlyWhileTheyHaveManagementAccess() {
        val host = account()
        val invited = account()
        val hostMembership = crewManager(host, "Guest event hosts")
        val invitedMembership = crewManager(invited, "Guest event collaborators")
        val draft = mapOf(
            "title" to "Joint guest event",
            "startsAt" to LocalDateTime.now(clock).plusDays(1),
            "capacity" to 10,
            "kusbfAssociated" to false,
            "visibilityType" to "LINK_ONLY",
            "joinPolicy" to "APPROVAL_REQUIRED",
            "hostCrewId" to hostMembership.crew.id
        )
        val eventId = field(mvc.perform(post("/api/dashboard/events").header("Authorization", bearer(host))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(draft)))
            .andExpect(status().isCreated), "id").toLong()
        val dashboard = "/api/dashboard/events/$eventId"
        mvc.perform(patch(dashboard).header("Authorization", bearer(host)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"status":"OPEN"}""")).andExpect(status().isOk)

        val invitations = "$dashboard/crew-invitations"
        val invitationId = field(mvc.perform(post(invitations).header("Authorization", bearer(host))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("crewId" to invitedMembership.crew.id))))
            .andExpect(status().isOk), "id")
        val linkEndpoint = "$dashboard/guest-verification/link"
        mvc.perform(post(linkEndpoint).header("Authorization", bearer(invited))).andExpect(status().isForbidden)
        mvc.perform(post("$invitations/$invitationId/response").header("Authorization", bearer(invited))
            .contentType(MediaType.APPLICATION_JSON).content("""{"accept":true}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("ACCEPTED"))

        val link = field(mvc.perform(post(linkEndpoint).header("Authorization", bearer(invited)))
            .andExpect(status().isOk), "linkToken")
        val phone = "010-0000-0016"
        val receipt = field(apply(link, applicationProof(link, phone, captureSms()), phone)
            .andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("PENDING")), "receiptCode")
        val roster = "$dashboard/guest-applications"
        mvc.perform(patch("$roster/$receipt").header("Authorization", bearer(invited))
            .contentType(MediaType.APPLICATION_JSON).content("""{"status":"JOINED"}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("JOINED"))
        mvc.perform(get(roster).header("Authorization", bearer(host)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data[0].status").value("JOINED"))
        val application = guestApplications.findByPublicCode(receipt)!!
        val approval = guestStates.findById(EventGuestApplicationStateId(eventId, application.applicationNumber, 2)).orElseThrow()
        assertThat(approval.changedByAccountId).isEqualTo(invited.id)

        invitedMembership.changeRole(CrewRole.CREW_MEMBER)
        memberships.saveAndFlush(invitedMembership)
        mvc.perform(get(roster).header("Authorization", bearer(invited))).andExpect(status().isForbidden)
    }

    @Test
    fun applicationKeepsTheQuestionFromItsOriginalLinkRevision() {
        val admin = account(admin = true)
        val event = event(admin)
        fun issueQuestion(question: String) = field(mvc.perform(post("${dashboard(event)}/link")
            .header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("optionalQuestion" to question))))
            .andExpect(status().isOk), "linkToken")
        val oldLink = issueQuestion("Preferred game?")
        val sent = captureSms()
        val initialPhone = "010-0000-0015"
        val oldReceipt = field(apply(oldLink, applicationProof(oldLink, initialPhone, sent), initialPhone, answer = "Co-op")
            .andExpect(status().isOk), "receiptCode")
        clock.advance(Duration.ofMinutes(1))
        val newLink = issueQuestion("Preferred time?")
        preview(oldLink).andExpect(status().isNotFound)
        preview(newLink).andExpect(jsonPath("$.data.optionalQuestion").value("Preferred time?"))
        val oldRow = guestLinks.findById(EventGuestLinkId(event.id!!, 1)).orElseThrow()
        assertThat(oldRow.optionalQuestion).isEqualTo("Preferred game?")
        assertThat(oldRow.revokedAt).isNotNull()
        val newRow = guestLinks.findById(EventGuestLinkId(event.id!!, 2)).orElseThrow()
        assertThat(newRow.revokedAt).isNull()
        assertThat(guestApplications.findByPublicCode(oldReceipt)!!.linkRevision).isEqualTo(1L)
        val proof = receiptProof(oldReceipt, initialPhone, sent)
        applicationAccess("lookup", oldReceipt, proof).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.question").value("Preferred game?"))
            .andExpect(jsonPath("$.data.answer").value("Co-op"))
    }

    private fun applicationProof(link: String, phone: String, sent: MutableList<Pair<String, String>>): String {
        val id = field(start(link, phone).andExpect(status().isOk), "challengeId")
        return field(confirm(link, id, sent.last().second).andExpect(status().isOk), "proofToken")
    }

    private fun receiptStart(code: String, phone: String) =
        publicPost("phone", mapOf("receiptCode" to code, "phoneNumber" to phone))

    private fun receiptProof(code: String, phone: String, sent: MutableList<Pair<String, String>>): String {
        val id = field(receiptStart(code, phone).andExpect(status().isOk), "challengeId")
        return field(publicPost("phone/confirm", mapOf("receiptCode" to code, "challengeId" to id, "code" to sent.last().second))
            .andExpect(status().isOk), "proofToken")
    }

    private fun apply(link: String, proof: String, phone: String, name: String = "Guest Test",
                      answer: String? = null, privacyVersion: Int = 1) =
        mvc.perform(post("/api/public/event-guest-applications").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("linkToken" to link, "proofToken" to proof, "phoneNumber" to phone,
                "name" to name, "school" to "External school", "crew" to "External crew", "answer" to answer,
                "privacyVersion" to privacyVersion))))

    private fun applicationAccess(action: String, receipt: String, proof: String) =
        mvc.perform(post("/api/public/event-guest-applications/$action").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("receiptCode" to receipt, "proofToken" to proof))))

    private fun captureSms(): MutableList<Pair<String, String>> {
        val sent = mutableListOf<Pair<String, String>>()
        doAnswer { call -> sent.add(call.getArgument<String>(0) to call.getArgument<String>(1)); null }
            .`when`(sender).sendVerificationCode(any(), any())
        return sent
    }

    private fun account(admin: Boolean = false): Account =
        accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = admin))

    private fun crewManager(account: Account, crewName: String): CrewMembership {
        val crew = crews.saveAndFlush(CoreCrew(name = crewName, status = CrewStatus.ACTIVE,
            crewPin = "1234", crewPinHash = "test-hash"))
        return memberships.saveAndFlush(CrewMembership(account = account, crew = crew,
            role = CrewRole.CREW_MANAGER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now(clock)))
    }

    private fun event(admin: Account, approval: Boolean = false, applicationStartsAt: LocalDateTime? = null, capacity: Int = 30): Event =
        events.saveAndFlush(Event(title = "Guest verification fixture", startsAt = LocalDateTime.now(clock).plusDays(1),
            applicationStartsAt = applicationStartsAt, capacity = capacity, createdByUserId = admin.id!!,
            organizerGroup = groups.saveAndFlush(EventOrganizerGroup(name = "Guest verification hosts")),
            status = EventStatus.OPEN, visibilityType = VisibilityType.LINK_ONLY, kusbfAssociated = false,
            joinPolicy = if (approval) JoinPolicy.APPROVAL_REQUIRED else JoinPolicy.INSTANT))

    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id!!)}"

    private fun dashboard(event: Event) = "/api/dashboard/events/${event.id}/guest-verification"

    private fun issue(admin: Account, event: Event): String =
        field(mvc.perform(post("${dashboard(event)}/link").header("Authorization", bearer(admin)))
            .andExpect(status().isOk), "linkToken")

    private fun preview(link: String) = publicPost("preview", mapOf("linkToken" to link))
    private fun start(link: String, phone: String) = publicPost("phone", mapOf("linkToken" to link, "phoneNumber" to phone))
    private fun confirm(link: String, challenge: String, code: String) = publicPost("phone/confirm",
        mapOf("linkToken" to link, "challengeId" to challenge, "code" to code))

    private fun publicPost(path: String, body: Map<String, String>) =
        mvc.perform(post("/api/public/event-guest-verification/$path")
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))

    private fun field(result: ResultActions, name: String) =
        json.readTree(result.andReturn().response.contentAsString).path("data").path(name).asString()
}
