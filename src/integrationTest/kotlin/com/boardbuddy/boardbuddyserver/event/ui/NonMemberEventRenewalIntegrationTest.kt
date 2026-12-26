package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.LocalDateTime

// One place in the waiting room, so the queue tests below see a second applicant wait.
@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false", "boardbuddy.admission.concurrent=1"])
@AutoConfigureMockMvc
@Import(EventApiIntegrationTest.ScenarioClockConfiguration::class)
class NonMemberEventRenewalIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("event_renewal_v2")
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired private lateinit var groups: com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
    @Autowired private lateinit var mvc: MockMvc
    @Autowired private lateinit var json: ObjectMapper
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var schools: SchoolRepository
    @Autowired private lateinit var phones: VerifiedPhoneIdentityRepository
    @Autowired private lateinit var crews: CoreCrewRepository
    @Autowired private lateinit var memberships: CrewMembershipRepository
    @Autowired private lateinit var events: EventRepository
    @Autowired private lateinit var consentItems: EventConsentItemRepository
    @Autowired private lateinit var participants: EventParticipantRepository
    @Autowired private lateinit var participantConsents: EventParticipantConsentRepository
    @Autowired private lateinit var nonMemberParticipants: EventNonMemberParticipantRepository
    @Autowired private lateinit var nonMemberConsents: EventNonMemberConsentRepository
    @Autowired private lateinit var jwt: FoundationJwtService
    @Autowired private lateinit var clock: EventApiIntegrationTest.ScenarioClock
    @MockitoBean private lateinit var sender: PhoneVerificationSender

    private val sentCodes = mutableListOf<Pair<String, String>>()

    @BeforeEach
    fun captureSmsCodes() {
        clock.reset()
        sentCodes.clear()
        doAnswer { invocation ->
            val phone = invocation.getArgument<String>(0)
            val code = invocation.getArgument<String>(1)
            sentCodes.add(phone to code)
            null
        }.`when`(sender).sendVerificationCode(any(), any())
    }

    @Test
    fun crewCollaborationCancelReinviteAndSharedUnifiedRosterWorkEndToEnd() {
        val externalSchool = schools.saveAndFlush(School(name = "고려대학교_${System.nanoTime()}"))

        val hostCrew = crews.saveAndFlush(CoreCrew(name = "연세대 스노보드부", status = CrewStatus.ACTIVE, crewPin = "1111", crewPinHash = "hash-1"))
        val coHostCrew = crews.saveAndFlush(CoreCrew(name = "한양대 설원", status = CrewStatus.ACTIVE, crewPin = "2222", crewPinHash = "hash-2"))

        val hostManager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val coHostManager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val member = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val outsider = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))

        val now = LocalDateTime.now()
        memberships.saveAndFlush(CrewMembership(account = hostManager, crew = hostCrew, role = CrewRole.CREW_MANAGER, status = CrewMembershipStatus.ACTIVE, joinedAt = now))
        memberships.saveAndFlush(CrewMembership(account = coHostManager, crew = coHostCrew, role = CrewRole.CREW_MANAGER, status = CrewMembershipStatus.ACTIVE, joinedAt = now))
        memberships.saveAndFlush(CrewMembership(account = member, crew = hostCrew, role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = now))

        // 1. Public schools catalog works without auth
        mvc.perform(get("/api/schools")).andExpect(status().isOk)

        // 2. Host manager creates event inviting co-host crew directly + enabling non-member applications
        val createRes = mvc.perform(
            post("/api/dashboard/events")
                .header("Authorization", bearer(hostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        mapOf(
                            "title" to "2027 KUSBF 대학 연합 스노보드 대회",
                            "description" to "전국 대학 크루 연합 친선 대회",
                            "activityType" to "SNOWBOARD",
                            "startsAt" to "2027-01-18T09:00:00",
                            "endsAt" to "2027-01-18T18:00:00",
                            "locationName" to "휘닉스 파크 슬로프",
                            "capacity" to 50,
                            "visibilityType" to "PUBLIC",
                            "joinPolicy" to "APPROVAL_REQUIRED",
                            "hostCrewId" to hostCrew.id,
                            "invitedCrewId" to coHostCrew.id,
                            "allowNonMemberApplications" to true
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.allowNonMemberApplications").value(true))
            .andReturn()

        val eventId = json.readTree(createRes.response.contentAsString).path("data").path("id").asLong()
        val eventCode = json.readTree(createRes.response.contentAsString).path("data").path("eventCode").asString()
        val eventEntity = events.findById(eventId).orElseThrow()

        // Add consent items + open event + set chat access
        val safetyItem = consentItems.saveAndFlush(
            EventConsentItem(
                event = eventEntity,
                category = ConsentCategory.RISK_ACKNOWLEDGEMENT,
                title = "안전 수칙 동의",
                content = "헬멧 착용 준수",
                contentHash = "hash-safety",
                responseType = ConsentResponseType.CHECKBOX,
                required = true,
                displayOrder = 0,
                documentVersion = 1,
                createdBy = hostManager
            )
        )
        val noteItem = consentItems.saveAndFlush(
            EventConsentItem(
                event = eventEntity,
                category = ConsentCategory.OTHER,
                title = "출전 종목",
                content = "알파인/프리스타일",
                contentHash = "hash-note",
                responseType = ConsentResponseType.TEXT,
                required = false,
                displayOrder = 1,
                documentVersion = 1,
                createdBy = hostManager
            )
        )
        val sensitiveConsentItem = consentItems.saveAndFlush(
            EventConsentItem(
                event = eventEntity,
                category = ConsentCategory.SENSITIVE_INFORMATION,
                title = "민감정보 수집·이용 동의",
                content = "행사 종료 후 30일까지 보관",
                contentHash = "hash-sensitive",
                responseType = ConsentResponseType.CHECKBOX,
                required = false,
                displayOrder = 2,
                documentVersion = 1,
                createdBy = hostManager
            )
        )
        val medicationItem = consentItems.saveAndFlush(
            EventConsentItem(
                event = eventEntity,
                category = ConsentCategory.MEDICATION_INFORMATION,
                title = "복용 약물",
                content = "선택 입력",
                contentHash = "hash-medication",
                responseType = ConsentResponseType.TEXTAREA,
                required = false,
                displayOrder = 3,
                documentVersion = 1,
                createdBy = hostManager
            )
        )
        eventEntity.status = EventStatus.OPEN
        eventEntity.chatUrl = "https://open.kakao.com/o/kusbf2027"
        eventEntity.chatPasscode = "2027"
        events.saveAndFlush(eventEntity)

        // 3. Cancel pending invitation, re-invite, decline, re-invite again, then accept!
        val invListRes = mvc.perform(get("/api/dashboard/events/$eventId/crew-invitations").header("Authorization", bearer(hostManager)))
            .andExpect(status().isOk)
            .andReturn()
        val firstInvId = json.readTree(invListRes.response.contentAsString).path("data")[0].path("id").asLong()

        mvc.perform(delete("/api/dashboard/events/$eventId/crew-invitations/$firstInvId").header("Authorization", bearer(hostManager)))
            .andExpect(status().isNoContent)

        val secondInvRes = mvc.perform(
            post("/api/dashboard/events/$eventId/crew-invitations")
                .header("Authorization", bearer(hostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("crewId" to coHostCrew.id)))
        ).andExpect(status().is2xxSuccessful).andReturn()
        val secondInvId = json.readTree(secondInvRes.response.contentAsString).path("data").path("id").asLong()

        // Co-host declines, then host re-invites (reopens DECLINED -> PENDING), then co-host accepts
        mvc.perform(
            post("/api/dashboard/events/$eventId/crew-invitations/$secondInvId/response")
                .header("Authorization", bearer(coHostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("accept" to false)))
        ).andExpect(status().isOk)

        mvc.perform(
            post("/api/dashboard/events/$eventId/crew-invitations")
                .header("Authorization", bearer(hostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("crewId" to coHostCrew.id)))
        ).andExpect(status().is2xxSuccessful)
            .andExpect(jsonPath("$.data.status").value("PENDING"))

        mvc.perform(
            post("/api/dashboard/events/$eventId/crew-invitations/$secondInvId/response")
                .header("Authorization", bearer(coHostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("accept" to true)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))

        // Event listing now shows coHostCrewName cleanly
        mvc.perform(get("/api/dashboard/events").header("Authorization", bearer(coHostManager)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].coHostCrewName").value("한양대 설원"))

        // Add one member participant to test unified roster
        participants.saveAndFlush(EventParticipant(event = eventEntity, account = member, status = ParticipantStatus.JOINED, joinedAt = now))

        // 4. Non-member public preview + SMS OTP + apply
        mvc.perform(get("/api/public/events/$eventCode"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.coHostCrewName").value("한양대 설원"))
            .andExpect(jsonPath("$.data.consentItems.length()").value(4))

        val phone = "010-7777-1001"
        val startOtpRes = mvc.perform(
            post("/api/public/events/$eventCode/non-member/phone")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("phoneNumber" to phone)))
        ).andExpect(status().isOk).andReturn()
        val challengeId = json.readTree(startOtpRes.response.contentAsString).path("data").path("challengeId").asString()
        val code = sentCodes.last().second

        val confirmOtpRes = mvc.perform(
            post("/api/public/events/$eventCode/non-member/phone/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("challengeId" to challengeId, "code" to code)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.existingAccountDetected").value(false))
            .andReturn()
        val proofToken = json.readTree(confirmOtpRes.response.contentAsString).path("data").path("proofToken").asString()

        fun applyWith(sensitiveConsent: Boolean = true, thirdPartyAccepted: Boolean? = true) = mvc.perform(
            post("/api/public/events/$eventCode/non-member/apply")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        mapOf(
                            "proofToken" to proofToken,
                            "phoneNumber" to phone,
                            "name" to "김외부",
                            "schoolId" to externalSchool.id,
                            "schoolName" to externalSchool.name,
                            "crewName" to "고려대 스노우폭스",
                            "privacyAccepted" to true,
                            "privacyVersion" to 2,
                            "thirdPartyAccepted" to thirdPartyAccepted,
                            "consentResponses" to listOf(
                                mapOf("consentItemId" to safetyItem.id, "agreed" to true),
                                mapOf("consentItemId" to noteItem.id, "responseText" to "프리스타일"),
                                mapOf("consentItemId" to sensitiveConsentItem.id, "agreed" to sensitiveConsent),
                                mapOf("consentItemId" to medicationItem.id, "responseText" to "천식 약")
                            )
                        )
                    )
                )
        )
        // Health answers are refused without the separate consent, and nothing is stored.
        applyWith(sensitiveConsent = false).andExpect(status().isBadRequest)
        // Version 2 asks for provision to the managers on its own, so collection alone is not enough.
        applyWith(thirdPartyAccepted = null).andExpect(status().isBadRequest)
        applyWith(thirdPartyAccepted = false).andExpect(status().isBadRequest)
        assertThat(nonMemberParticipants.existsByEventId(eventId)).isFalse()

        val applyRes = applyWith().andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andExpect(jsonPath("$.data.conversionToken").isNotEmpty)
            .andReturn()

        val receiptCode = json.readTree(applyRes.response.contentAsString).path("data").path("receiptCode").asString()
        val conversionToken = json.readTree(applyRes.response.contentAsString).path("data").path("conversionToken").asString()

        assertThat(nonMemberParticipants.findAll().single { it.publicCode == receiptCode }.privacyVersion).isEqualTo(2)

        // 5. Outsider cannot access unified roster; co-host manager CAN manage non-members identically!
        mvc.perform(get("/api/dashboard/events/$eventId/roster").header("Authorization", bearer(outsider)))
            .andExpect(status().isForbidden)

        mvc.perform(get("/api/dashboard/events/$eventId/roster").header("Authorization", bearer(coHostManager)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(2))

        // The roster never carries health answers; the response sheet reveals them with a logged reason.
        val rosterBody = mvc.perform(get("/api/dashboard/events/$eventId/roster").header("Authorization", bearer(coHostManager)))
            .andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)
        assertThat(rosterBody).contains("프리스타일", "비공개").doesNotContain("천식 약")
        mvc.perform(get("/api/dashboard/events/$eventId/consent-responses").header("Authorization", bearer(hostManager)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.participants[?(@.participantKey == 'NM-$receiptCode')].answers[?(@.consentItemId == ${medicationItem.id})].masked").value(true))
        val revealed = mvc.perform(
            post("/api/dashboard/events/$eventId/consent-responses/reveal")
                .header("Authorization", bearer(hostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("reason" to "현장 안전 준비")))
        ).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)
        assertThat(revealed).contains("천식 약")

        // Co-host approves non-member & updates payment/memo
        mvc.perform(
            patch("/api/dashboard/events/$eventId/non-members/$receiptCode/status")
                .header("Authorization", bearer(coHostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("status" to "JOINED")))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("JOINED"))

        mvc.perform(
            patch("/api/dashboard/events/$eventId/non-members/$receiptCode/management")
                .header("Authorization", bearer(coHostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("paymentStatus" to "PAID", "managerMemo" to "현장 확인")))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))
            .andExpect(jsonPath("$.data.managerMemo").value("현장 확인"))

        // 6. Receipt lookup via SMS reveals unlocked chat room when JOINED
        clock.advance(Duration.ofSeconds(65))
        val lookupStartRes = mvc.perform(
            post("/api/public/non-member-applications/lookup/phone")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("receiptCode" to receiptCode, "phoneNumber" to phone)))
        ).andExpect(status().isOk).andReturn()
        val lookupChallengeId = json.readTree(lookupStartRes.response.contentAsString).path("data").path("challengeId").asString()
        val lookupCode = sentCodes.last().second

        val lookupConfirmRes = mvc.perform(
            post("/api/public/non-member-applications/lookup/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("receiptCode" to receiptCode, "challengeId" to lookupChallengeId, "code" to lookupCode)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.receipt.status").value("JOINED"))
            .andExpect(jsonPath("$.data.receipt.chatAccess.chatUrl").value("https://open.kakao.com/o/kusbf2027"))
            .andReturn()
        assertThat(json.readTree(lookupConfirmRes.response.contentAsString).path("data").path("proofToken").asString()).isNotBlank()

        // 7. Optional Student Account conversion via SNS: prefill, phone-change rejection, then clean conversion!
        val pendingAccount = accounts.saveAndFlush(Account(status = AccountStatus.PENDING_PROFILE))
        mvc.perform(
            post("/api/accounts/non-member-conversion/prefill")
                .header("Authorization", bearer(pendingAccount))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("conversionToken" to conversionToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.valid").value(true))
            .andExpect(jsonPath("$.data.phoneNumber").value(phone))
            .andExpect(jsonPath("$.data.schoolId").value(externalSchool.id))
            .andExpect(jsonPath("$.data.linkedEventCount").value(1))

        // Changing phone number without fresh SMS verification is rejected
        mvc.perform(
            put("/api/accounts/${pendingAccount.id}/profile")
                .header("Authorization", bearer(pendingAccount))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        mapOf(
                            "userType" to "KUSBF",
                            "displayName" to "김외부",
                            "schoolId" to externalSchool.id,
                            "studentNumber" to "20249999",
                            "gender" to "MALE",
                            "phoneNumber" to "010-8888-9999",
                            "nonMemberConversionToken" to conversionToken
                        )
                    )
                )
        ).andExpect(status().isBadRequest)

        // Keeping verified phone succeeds & auto-migrates event participation + consents without double-counting!
        mvc.perform(
            put("/api/accounts/${pendingAccount.id}/profile")
                .header("Authorization", bearer(pendingAccount))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        mapOf(
                            "userType" to "KUSBF",
                            "displayName" to "김외부",
                            "schoolId" to externalSchool.id,
                            "studentNumber" to "20249999",
                            "gender" to "MALE",
                            "phoneNumber" to phone,
                            "nonMemberConversionToken" to conversionToken
                        )
                    )
                )
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)

        // Unified roster still has exactly 2 participants (no double count!)
        mvc.perform(get("/api/dashboard/events/$eventId/roster").header("Authorization", bearer(hostManager)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(2))

        val migrated = participants.findByEventIdAndAccountId(eventId, pendingAccount.id!!).orElseThrow()
        assertThat(migrated.status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(migrated.declaredSchoolName).isEqualTo(externalSchool.name)
        assertThat(migrated.declaredCrewName).isEqualTo("고려대 스노우폭스")
        assertThat(migrated.convertedFromNonMemberId).isNotNull()
        assertThat(participantConsents.findByParticipantIdOrderByConsentItemDisplayOrderAsc(migrated.id!!)).hasSize(4)
        assertThat(nonMemberParticipants.findByPublicCode(receiptCode).orElseThrow().convertedParticipant?.id).isEqualTo(migrated.id)

        // Toggle-only PATCH turns off non-member applications cleanly
        mvc.perform(
            patch("/api/dashboard/events/$eventId")
                .header("Authorization", bearer(hostManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("allowNonMemberApplications" to false)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.allowNonMemberApplications").value(false))
    }

    @Test
    fun nonMemberCancelAndLinkToAlreadyActiveAccountWorkEndToEnd() {
        val school = schools.saveAndFlush(School(name = "서울대학교_${System.nanoTime()}"))
        val crew = crews.saveAndFlush(CoreCrew(name = "서울대 보드부", status = CrewStatus.ACTIVE, crewPin = "3333", crewPinHash = "hash-3"))
        val manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        memberships.saveAndFlush(CrewMembership(account = manager, crew = crew, role = CrewRole.CREW_CAPTAIN, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))

        val created = json.readTree(
            mvc.perform(
                post("/api/dashboard/events")
                    .header("Authorization", bearer(manager))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            mapOf(
                                "title" to "2027 대학 연합 스노보드 기초 강습",
                                "startsAt" to "2027-02-01T10:00:00",
                                "capacity" to 30,
                                "hostCrewId" to crew.id,
                                "visibilityType" to "PUBLIC",
                                "joinPolicy" to "INSTANT",
                                "allowNonMemberApplications" to true
                            )
                        )
                    )
            ).andExpect(status().isCreated).andReturn().response.contentAsString
        ).path("data")
        val eventId = created.path("id").asLong()
        val eventCode = created.path("eventCode").asString()
        val eventEntity = events.findById(eventId).orElseThrow()
        eventEntity.status = EventStatus.OPEN
        events.saveAndFlush(eventEntity)

        val notice = consentItems.saveAndFlush(EventConsentItem(event = eventEntity, category = ConsentCategory.OTHER,
            title = "사진 촬영", content = "사진 촬영에 동의합니다.", contentHash = "a".repeat(64), responseType = ConsentResponseType.CHECKBOX,
            required = false, displayOrder = 0, documentVersion = 1, createdBy = manager))

        // Non-member #1 applies then cancels via lookup proof
        val phone1 = "010-7777-2001"
        val ch1 = json.readTree(
            mvc.perform(
                post("/api/public/events/$eventCode/non-member/phone")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(mapOf("phoneNumber" to phone1)))
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("challengeId").asString()
        val proof1 = json.readTree(
            mvc.perform(
                post("/api/public/events/$eventCode/non-member/phone/confirm")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(mapOf("challengeId" to ch1, "code" to sentCodes.last().second)))
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("proofToken").asString()

        fun applyAsOne(agreed: Boolean) = mvc.perform(
            post("/api/public/events/$eventCode/non-member/apply")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        mapOf(
                            "proofToken" to proof1,
                            "phoneNumber" to phone1,
                            "name" to "취소신청자",
                            "schoolName" to "성균관대학교",
                            "crewName" to "성대 스노우",
                            "privacyAccepted" to true,
                            "consentResponses" to listOf(mapOf("consentItemId" to notice.id, "agreed" to agreed))
                        )
                    )
                )
        )
        val receipt1 = json.readTree(
            applyAsOne(true).andExpect(status().isOk)
                .andExpect(jsonPath("$.data.status").value("JOINED"))
                .andReturn().response.contentAsString
        ).path("data").path("receiptCode").asString()

        clock.advance(Duration.ofSeconds(65))
        val lch1 = json.readTree(
            mvc.perform(
                post("/api/public/non-member-applications/lookup/phone")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(mapOf("receiptCode" to receipt1, "phoneNumber" to phone1)))
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("challengeId").asString()
        val lproof1 = json.readTree(
            mvc.perform(
                post("/api/public/non-member-applications/lookup/confirm")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(mapOf("receiptCode" to receipt1, "challengeId" to lch1, "code" to sentCodes.last().second)))
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("proofToken").asString()

        mvc.perform(
            post("/api/public/non-member-applications/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("receiptCode" to receipt1, "proofToken" to lproof1)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELLED"))

        // Applying again reuses the cancelled application and replaces its answers instead of failing on them.
        applyAsOne(false).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("JOINED"))
            .andExpect(jsonPath("$.data.receiptCode").value(receipt1))
        val reapplied = nonMemberParticipants.findAll().single { it.publicCode == receipt1 }
        assertThat(nonMemberConsents.findByParticipantIdIn(listOf(reapplied.id!!)).map { it.consentItem.id to it.agreed })
            .containsExactly(notice.id to false)

        // Non-member #2 has an existing ACTIVE account with matching phone -> existingAccountDetected = true & /link merges!
        val phone2 = "010-7777-2002"
        val existingActive = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        phones.saveAndFlush(VerifiedPhoneIdentity(account = existingActive, normalizedPhoneNumber = "+821077772002", verifiedAt = LocalDateTime.now()))

        val ch2 = json.readTree(
            mvc.perform(
                post("/api/public/events/$eventCode/non-member/phone")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(mapOf("phoneNumber" to phone2)))
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("challengeId").asString()
        val confirm2 = json.readTree(
            mvc.perform(
                post("/api/public/events/$eventCode/non-member/phone/confirm")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(mapOf("challengeId" to ch2, "code" to sentCodes.last().second)))
            ).andExpect(status().isOk)
                .andExpect(jsonPath("$.data.existingAccountDetected").value(true))
                .andReturn().response.contentAsString
        ).path("data")

        val convToken2 = json.readTree(
            mvc.perform(
                post("/api/public/events/$eventCode/non-member/apply")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            mapOf(
                                "proofToken" to confirm2.path("proofToken").asString(),
                                "phoneNumber" to phone2,
                                "name" to "기존회원",
                                "schoolName" to school.name,
                                "crewName" to "외부크루",
                                "privacyAccepted" to true
                            )
                        )
                    )
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("conversionToken").asString()

        mvc.perform(
            post("/api/accounts/non-member-conversion/link")
                .header("Authorization", bearer(existingActive))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(mapOf("conversionToken" to convToken2)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.migratedEventCount").value(1))
    }

    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id!!)}"
    @Test
    fun guestWaitsBeforeOpeningAndNeedsATicketAndCurrentConsentToApply() {
        val owner = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val group = groups.saveAndFlush(com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup(name = "Preparation hosts"))
        val event = events.saveAndFlush(Event(title = "Prepared FCFS", startsAt = LocalDateTime.now(clock).plusDays(2),
            applicationStartsAt = LocalDateTime.now(clock).plusMinutes(1), capacity = 1, organizerGroup = group,
            createdByUserId = owner.id!!, visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT,
            status = EventStatus.OPEN, kusbfAssociated = false, allowNonMemberApplications = true))
        val item = consentItems.saveAndFlush(EventConsentItem(event = event, category = ConsentCategory.OTHER,
            title = "Current safety rules", content = "Review version two", contentHash = "current-hash",
            responseType = ConsentResponseType.CHECKBOX, required = true, displayOrder = 0, documentVersion = 2, createdBy = owner))
        val code = event.publicCode!!
        fun publicPost(path: String, payload: Any) = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload)))
        val phone = "010-6666-8888"
        val started = publicPost("/api/public/events/$code/non-member/phone", mapOf("phoneNumber" to phone))
            .andExpect(status().isOk).andReturn()
        val challenge = json.readTree(started.response.contentAsString).path("data").path("challengeId").asString()
        val confirmed = publicPost("/api/public/events/$code/non-member/phone/confirm", mapOf("challengeId" to challenge, "code" to sentCodes.last().second))
            .andExpect(status().isOk).andReturn()
        val proof = json.readTree(confirmed.response.contentAsString).path("data").path("proofToken").asString()
        val queuePath = "/api/public/events/$code/non-member/admission"
        // Before opening the verified guest waits in the room; the order is drawn at the opening instant.
        publicPost(queuePath, mapOf("proofToken" to proof)).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("WAITING")).andExpect(jsonPath("$.data.opensAt").isNumber)
        val payload = mutableMapOf<String, Any>("proofToken" to proof, "phoneNumber" to phone, "name" to "Prepared guest",
            "schoolName" to "Test school", "crewName" to "Test crew", "privacyAccepted" to true,
            "consentResponses" to listOf(mapOf("consentItemId" to item.id, "agreed" to true, "documentVersion" to 1, "contentHash" to "old-hash")))
        publicPost("/api/public/events/$code/non-member/apply", payload).andExpect(status().isConflict)
        clock.advance(Duration.ofSeconds(61))
        // A member arriving after opening queues behind everyone who waited before it.
        mvc.perform(post("/api/events/${event.id}/admission").header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("WAITING")).andExpect(jsonPath("$.data.position").value(1))
        val admitted = publicPost(queuePath, mapOf("proofToken" to proof, "action" to "STATUS")).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("ADMITTED")).andReturn()
        val ticket = json.readTree(admitted.response.contentAsString).path("data").path("ticket").asString()
        // Someone is waiting, so an application without the ticket cannot overtake them.
        publicPost("/api/public/events/$code/non-member/apply", payload).andExpect(status().isTooManyRequests)
        fun apply(body: Any) = mvc.perform(post("/api/public/events/$code/non-member/apply").header("X-Admission-Ticket", ticket)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
        apply(payload).andExpect(status().isConflict)
        assertThat(nonMemberParticipants.countByEventIdAndStatusAndConvertedParticipantIsNull(event.id!!, ParticipantStatus.JOINED)).isZero()
        payload["consentResponses"] = listOf(mapOf("consentItemId" to item.id, "agreed" to true, "documentVersion" to 2, "contentHash" to "current-hash"))
        payload["consentRevision"] = "outdated-catalog"
        apply(payload).andExpect(status().isConflict)
        val preview = mvc.perform(get("/api/public/events/$code")).andExpect(status().isOk).andReturn()
        payload["consentRevision"] = json.readTree(preview.response.contentAsString).path("data").path("consentRevision").asString()
        apply(payload).andExpect(status().isOk)
        // A replay returns the receipt before the ticket is checked.
        publicPost("/api/public/events/$code/non-member/apply", payload).andExpect(status().isOk)
        assertThat(nonMemberParticipants.countByEventIdAndStatusAndConvertedParticipantIsNull(event.id!!, ParticipantStatus.JOINED)).isEqualTo(1)
        clock.advance(Duration.ofMinutes(16))
        publicPost(queuePath, mapOf("proofToken" to proof)).andExpect(status().isForbidden)
    }

}
