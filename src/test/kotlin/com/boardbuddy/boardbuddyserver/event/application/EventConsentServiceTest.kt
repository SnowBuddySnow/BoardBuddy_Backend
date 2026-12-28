package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberParticipant
import com.boardbuddy.boardbuddyserver.event.domain.NonMemberProfile
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentDraftRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.mock
import org.mockito.ArgumentCaptor
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class EventConsentServiceTest {

    companion object {
        private val CLOCK = Clock.fixed(
            Instant.parse("2026-07-23T12:00:00Z"),
            ZoneId.of("Asia/Seoul")
        )
        private val NOW = LocalDateTime.of(2026, 7, 23, 21, 0)
    }

    @Mock lateinit var collaboration: EventCrewCollaborationService
    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var accountProfileRepository: AccountProfileRepository
    @Mock lateinit var eventRepository: EventRepository
    @Mock lateinit var participantRepository: EventParticipantRepository
    @Mock lateinit var consentItemRepository: EventConsentItemRepository
    @Mock lateinit var participantConsentRepository: EventParticipantConsentRepository
    @Mock lateinit var participantConsentDraftRepository: EventParticipantConsentDraftRepository
    @Mock lateinit var managerActionLogRepository: ManagerActionLogRepository
    @Mock lateinit var organizerGroupService: OrganizerGroupService
    @Mock lateinit var xlsxWriter: SimpleXlsxWriter
    @Mock lateinit var nonMemberParticipants: EventNonMemberParticipantRepository
    @Mock lateinit var nonMemberConsents: EventNonMemberConsentRepository

    private lateinit var service: EventConsentService

    @BeforeEach
    fun setUp() {
        service = EventConsentService(
            CLOCK,
            accountRepository,
            accountProfileRepository,
            eventRepository,
            participantRepository,
            consentItemRepository,
            participantConsentRepository,
            participantConsentDraftRepository,
            managerActionLogRepository,
            organizerGroupService,
            collaboration,
            xlsxWriter,
            mock(),
            nonMemberParticipants,
            nonMemberConsents
        )
    }

    private fun testEvent(
        id: Long = 10L,
        title: String = "Test Event",
        consentWindowMinutes: Int? = null,
        createdByUserId: Long = 1L,
        organizerGroup: EventOrganizerGroup = EventOrganizerGroup(id = 40L, name = "Organizer")
    ): Event {
        return Event(
            id = id,
            title = title,
            startsAt = NOW.plusDays(1),
            capacity = 10,
            consentWindowMinutes = consentWindowMinutes,
            createdByUserId = createdByUserId,
            organizerGroup = organizerGroup,
            visibilityType = VisibilityType.PUBLIC,
            joinPolicy = JoinPolicy.INSTANT,
            status = EventStatus.OPEN
        )
    }

    private fun testParticipant(
        id: Long? = null,
        event: Event,
        account: Account = Account(id = 1L),
        status: ParticipantStatus = ParticipantStatus.JOINED,
        joinedAt: LocalDateTime = NOW,
        consentCompletedAt: LocalDateTime? = null
    ): EventParticipant {
        return EventParticipant(
            id = id,
            event = event,
            account = account,
            status = status,
            joinedAt = joinedAt,
            consentCompletedAt = consentCompletedAt
        )
    }

    @Test
    fun joiningWithConsentItemsHoldsTheSlotUntilTheDeadline() {
        val event = testEvent(id = 10L, consentWindowMinutes = 7)
        val participant = testParticipant(event = event, status = ParticipantStatus.JOINED)
        whenever(consentItemRepository.countByEventId(10L)).thenReturn(2L)

        val prepared = service.prepareForConsent(event, participant, ParticipantStatus.JOINED)

        assertThat(prepared).isTrue()
        assertThat(participant.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
        assertThat(participant.consentTargetStatus).isEqualTo(ParticipantStatus.JOINED)
        assertThat(participant.consentDueAt).isEqualTo(NOW.plusMinutes(7))
    }

    @Test
    fun participantDraftCanBeSavedAndRestoredBeforeFinalSubmission() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val phone = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.PHONE)

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(phone))

        val result = service.saveDraft(
            20L,
            10L,
            listOf(
                EventConsentService.ConsentResponseCommand(
                    1L,
                    1,
                    "a".repeat(64),
                    null,
                    "010-1234-5678"
                )
            )
        )

        assertThat(result.responses).isEmpty()
        assertThat(result.drafts)
            .extracting<String> { it.responseText }
            .containsExactly("010-1234-5678")
        verify(participantConsentDraftRepository).deleteByParticipantId(30L)
        verify(participantConsentDraftRepository).flush()
        verify(participantConsentDraftRepository).saveAll(result.drafts)
    }

    @Test
    fun managerResponseSheetMasksPrivateValuesByDefault() {
        val manager = Account(id = 20L)
        val participantAccount = Account(id = 21L)
        val group = EventOrganizerGroup(id = 40L, name = "Organizer")
        val event = testEvent(
            id = 10L,
            title = "Safety day",
            createdByUserId = 20L,
            organizerGroup = group
        )
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = participantAccount,
            status = ParticipantStatus.JOINED,
            joinedAt = NOW.minusHours(1),
            consentCompletedAt = NOW.minusMinutes(30)
        )
        val phone = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.PHONE)
        val answer = EventParticipantConsent(
            participant = participant,
            consentItem = phone,
            responseText = "010-1234-5678",
            respondedAt = NOW.minusMinutes(30),
            documentVersion = 1,
            contentHash = "a".repeat(64),
            titleSnapshot = phone.title,
            contentSnapshot = phone.content
        )
        val profile = AccountProfile(
            accountId = 21L,
            account = participantAccount,
            displayName = "Participant Kim",
            gender = ProfileGender.FEMALE
        )

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(manager))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(organizerGroupService.canManageParties(manager, 40L)).thenReturn(true)
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L)).thenReturn(listOf(phone))
        whenever(participantRepository.findByEventId(10L)).thenReturn(listOf(participant))
        whenever(accountProfileRepository.findByAccountIdIn(any())).thenReturn(listOf(profile))
        whenever(participantConsentRepository.findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(10L))
            .thenReturn(listOf(answer))

        val sheet = service.getManagerResponseSheet(20L, 10L)

        assertThat(sheet.canRevealSensitive).isTrue()
        assertThat(sheet.privateValuesRevealed).isFalse()
        assertThat(sheet.items).extracting<EventConsentService.PrivacyLevel> { it.privacyLevel }
            .containsExactly(EventConsentService.PrivacyLevel.PERSONAL)
        assertThat(sheet.participants.first().displayName).isEqualTo("Participant Kim")
        val firstAnswer = sheet.participants.first().answers.first()
        assertThat(firstAnswer.masked).isTrue()
        assertThat(firstAnswer.responseText).isEqualTo("•••-••••-5678")
    }

    @Test
    fun allRequiredAndOptionalResponsesCompleteRegistration() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val required = consentItem(1L, true, 0, "a".repeat(64))
        val optional = consentItem(2L, false, 1, "b".repeat(64))

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(required, optional))
        whenever(participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(30L))
            .thenReturn(emptyList())

        val result = service.submitResponses(
            20L,
            10L,
            listOf(
                EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), true, null),
                EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), false, null)
            ),
            "127.0.0.1",
            "test-agent"
        )

        assertThat(result.participant.status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(result.participant.consentCompletedAt).isEqualTo(NOW)
        val responseCaptor = ArgumentCaptor.forClass(EventParticipantConsent::class.java)
        verify(participantConsentRepository, times(2)).save(responseCaptor.capture())
        assertThat(responseCaptor.allValues)
            .extracting<Boolean> { it.agreed }
            .containsExactly(true, false)
    }

    @Test
    fun refusingARequiredItemDoesNotCompleteRegistration() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val required = consentItem(1L, true, 0, "a".repeat(64))

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(required))

        assertThatThrownBy {
            service.submitResponses(
                20L,
                10L,
                listOf(EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), false, null)),
                null,
                null
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Required consent")
        assertThat(participant.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
    }

    @Test
    fun expiredConsentCancelsTheApplication() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW)

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))

        assertThatThrownBy { service.submitResponses(20L, 10L, emptyList(), null, null) }
            .isInstanceOf(ConsentDeadlineExpiredException::class.java)
        assertThat(participant.status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participant.cancellationReason).isEqualTo("CONSENT_DEADLINE_EXPIRED")
        verify(participantRepository).save(participant)
    }

    @Test
    fun independentTextAndInformationItemsSubmitInOneTransaction() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val emergencyContact = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.PHONE)
        val email = consentItem(2L, true, 1, "b".repeat(64), ConsentResponseType.EMAIL)
        val medication = consentItem(3L, false, 2, "c".repeat(64), ConsentResponseType.TEXTAREA)
        val notice = consentItem(4L, false, 3, "d".repeat(64), ConsentResponseType.INFORMATION)

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(emergencyContact, email, medication, notice))
        whenever(participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(30L))
            .thenReturn(emptyList())

        service.submitResponses(
            20L,
            10L,
            listOf(
                EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), null, " 010-1234-5678 "),
                EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), null, "person@example.com"),
                EventConsentService.ConsentResponseCommand(3L, 1, "c".repeat(64), null, null),
                EventConsentService.ConsentResponseCommand(4L, 1, "d".repeat(64), null, null)
            ),
            null,
            null
        )

        val responseCaptor = ArgumentCaptor.forClass(EventParticipantConsent::class.java)
        verify(participantConsentRepository, times(4)).save(responseCaptor.capture())
        assertThat(responseCaptor.allValues)
            .extracting<String?> { it.responseText }
            .containsExactly("010-1234-5678", "person@example.com", null, null)
    }

    @Test
    fun malformedValidatedFieldDoesNotCompleteRegistration() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val email = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.EMAIL)

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(email))

        assertThatThrownBy {
            service.submitResponses(
                20L,
                10L,
                listOf(
                    EventConsentService.ConsentResponseCommand(
                        1L,
                        1,
                        "a".repeat(64),
                        null,
                        "not-an-email"
                    )
                ),
                null,
                null
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("email address")
        assertThat(participant.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
    }

    @Test
    fun healthInformationRequiresSeparateSensitiveInformationConsent() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(
            id = 30L,
            event = event,
            account = account,
            status = ParticipantStatus.JOINED
        )
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val sensitiveConsent = EventConsentItem(
            id = 1L,
            category = ConsentCategory.SENSITIVE_INFORMATION,
            title = "Sensitive information consent",
            content = "Purpose and retention",
            contentHash = "a".repeat(64),
            responseType = ConsentResponseType.CHECKBOX,
            required = false,
            displayOrder = 0,
            documentVersion = 1,
            event = event,
            createdBy = Account(id = 1L)
        )
        val medication = EventConsentItem(
            id = 2L,
            category = ConsentCategory.MEDICATION_INFORMATION,
            title = "Medication",
            content = "Medication details",
            contentHash = "b".repeat(64),
            responseType = ConsentResponseType.TEXTAREA,
            required = false,
            displayOrder = 1,
            documentVersion = 1,
            event = event,
            createdBy = Account(id = 1L)
        )

        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
            .thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(sensitiveConsent, medication))

        assertThatThrownBy {
            service.submitResponses(
                20L,
                10L,
                listOf(
                    EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), false, null),
                    EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), null, "Carries an EpiPen")
                ),
                null,
                null
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Sensitive-information consent")
        assertThat(participant.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
    }

    @Test
    fun tickedHealthAnswerNeedsTheSensitiveConsentAndAnUntouchedOneIsNotKeptWithoutIt() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val consent = consentItem(1L, false, 0, "a".repeat(64)).also { it.category = ConsentCategory.SENSITIVE_INFORMATION }
        val vegetarian = consentItem(2L, false, 1, "b".repeat(64)).also { it.category = ConsentCategory.DIETARY_ACCESSIBILITY }
        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L)).thenReturn(listOf(consent, vegetarian))
        val saved = mutableListOf<EventParticipantConsent>()
        whenever(participantConsentRepository.save(any<EventParticipantConsent>()))
            .thenAnswer { call -> call.getArgument<EventParticipantConsent>(0).also(saved::add) }
        fun submit(agreed: Boolean, ticked: Boolean): Pair<ParticipantStatus, List<Boolean?>> {
            val participant = testParticipant(id = 30L, event = event, account = account)
            participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
            whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L)).thenReturn(Optional.of(participant))
            saved.clear()
            service.submitResponses(20L, 10L, listOf(
                EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), agreed, null),
                EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), ticked, null)
            ), null, null)
            return participant.status to saved.map { it.agreed }
        }

        assertThatThrownBy { submit(agreed = false, ticked = true) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Sensitive-information consent")
        assertThat(saved).isEmpty()
        assertThat(submit(agreed = false, ticked = false)).isEqualTo(ParticipantStatus.JOINED to listOf(false, null))
        assertThat(submit(agreed = true, ticked = true)).isEqualTo(ParticipantStatus.JOINED to listOf(true, true))
        assertThat(submit(agreed = true, ticked = false)).isEqualTo(ParticipantStatus.JOINED to listOf(true, false))
    }

    @Test
    fun draftKeepsHealthAnswersOnlyTogetherWithTheSensitiveConsent() {
        val account = Account(id = 20L)
        val event = testEvent(id = 10L)
        val participant = testParticipant(id = 30L, event = event, account = account)
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10))
        val consent = consentItem(1L, false, 0, "a".repeat(64)).also { it.category = ConsentCategory.SENSITIVE_INFORMATION }
        val medication = consentItem(2L, false, 1, "b".repeat(64), ConsentResponseType.TEXTAREA)
            .also { it.category = ConsentCategory.MEDICATION_INFORMATION }
        val level = consentItem(3L, false, 2, "c".repeat(64), ConsentResponseType.TEXT)
        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(account))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L)).thenReturn(Optional.of(participant))
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
            .thenReturn(listOf(consent, medication, level))
        fun draft(agreed: Boolean?) = service.saveDraft(20L, 10L, listOf(
            EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), agreed, null),
            EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), null, "천식 약"),
            EventConsentService.ConsentResponseCommand(3L, 1, "c".repeat(64), null, "중급")
        )).drafts.mapNotNull { it.responseText }

        assertThat(draft(null)).containsExactly("중급")
        assertThat(draft(false)).containsExactly("중급")
        assertThat(draft(true)).containsExactly("천식 약", "중급")
    }

    @Test
    fun responseSheetListsNonMembersAndRevealsTheirHealthAnswersOnlyWithALoggedReason() {
        val manager = Account(id = 20L)
        val event = testEvent(id = 10L, createdByUserId = 20L)
        val medication = consentItem(2L, false, 1, "b".repeat(64), ConsentResponseType.TEXTAREA)
            .also { it.category = ConsentCategory.MEDICATION_INFORMATION }
        val applicant = EventNonMemberParticipant(
            id = 30L, event = event, nonMember = NonMemberProfile(id = 5L, name = "김외부"),
            declaredSchoolName = "학교", declaredCrewName = "크루", status = ParticipantStatus.JOINED, joinedAt = NOW
        )
        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(manager))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(organizerGroupService.canManageParties(manager, 40L)).thenReturn(true)
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L)).thenReturn(listOf(medication))
        whenever(nonMemberParticipants.findByEventIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(10L))
            .thenReturn(listOf(applicant))
        whenever(nonMemberConsents.findByParticipantIdIn(listOf(30L))).thenReturn(listOf(
            EventNonMemberConsent(
                participant = applicant, consentItem = medication, responseText = "천식 약", documentVersion = 1,
                titleSnapshot = medication.title, contentSnapshot = medication.content,
                contentHash = medication.contentHash, respondedAt = NOW
            )
        ))

        val hidden = service.getManagerResponseSheet(20L, 10L).participants.single()
        assertThat(hidden.accountId).isNull()
        assertThat(hidden.displayName).isEqualTo("김외부 (비회원)")
        assertThat(hidden.answers.single().masked).isTrue()
        assertThat(hidden.answers.single().responseText).isNull()

        assertThatThrownBy { service.revealManagerResponseSheet(20L, 10L, " ") }
            .isInstanceOf(IllegalArgumentException::class.java)
        val revealed = service.revealManagerResponseSheet(20L, 10L, "현장 안전 준비").participants.single()
        assertThat(revealed.answers.single().responseText).isEqualTo("천식 약")
        verify(managerActionLogRepository).save(any())
    }

    @Test
    fun responseSheetHidesTickedHealthBoxesUntilRevealedButShowsTheConsentItself() {
        val manager = Account(id = 20L)
        val event = testEvent(id = 10L, createdByUserId = 20L)
        val medication = consentItem(2L, false, 1, "b".repeat(64)).also { it.category = ConsentCategory.MEDICATION_INFORMATION }
        val consent = consentItem(3L, false, 2, "c".repeat(64)).also { it.category = ConsentCategory.SENSITIVE_INFORMATION }
        val expired = consentItem(4L, false, 3, "d".repeat(64)).also { it.category = ConsentCategory.DIETARY_ACCESSIBILITY }
        val applicant = EventNonMemberParticipant(
            id = 30L, event = event, nonMember = NonMemberProfile(id = 5L, name = "김외부"),
            declaredSchoolName = "학교", declaredCrewName = "크루", status = ParticipantStatus.JOINED, joinedAt = NOW
        )
        fun answer(item: EventConsentItem, agreed: Boolean?) = EventNonMemberConsent(
            participant = applicant, consentItem = item, agreed = agreed, documentVersion = 1, titleSnapshot = item.title,
            contentSnapshot = item.content, contentHash = item.contentHash, respondedAt = NOW
        )
        whenever(accountRepository.findById(20L)).thenReturn(Optional.of(manager))
        whenever(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        whenever(organizerGroupService.canManageParties(manager, 40L)).thenReturn(true)
        whenever(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L)).thenReturn(listOf(medication, consent, expired))
        whenever(nonMemberParticipants.findByEventIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(10L))
            .thenReturn(listOf(applicant))
        whenever(nonMemberConsents.findByParticipantIdIn(listOf(30L)))
            .thenReturn(listOf(answer(medication, true), answer(consent, true), answer(expired, null)))

        val hidden = service.getManagerResponseSheet(20L, 10L).participants.single().answers
        assertThat(hidden.map { it.masked }).containsExactly(true, false, false)
        assertThat(hidden.map { it.agreed }).containsExactly(null, true, null)

        val revealed = service.revealManagerResponseSheet(20L, 10L, "현장 안전 준비").participants.single().answers
        assertThat(revealed.map { it.masked }).containsExactly(false, false, false)
        assertThat(revealed.map { it.agreed }).containsExactly(true, true, null)
    }

    private fun consentItem(
        id: Long,
        required: Boolean,
        displayOrder: Int,
        hash: String,
        responseType: ConsentResponseType = ConsentResponseType.CHECKBOX
    ): EventConsentItem {
        return EventConsentItem(
            id = id,
            category = ConsentCategory.OTHER,
            title = "Consent $id",
            content = "Content $id",
            contentHash = hash,
            responseType = responseType,
            required = required,
            displayOrder = displayOrder,
            documentVersion = 1,
            event = testEvent(id = 10L),
            createdBy = Account(id = 1L)
        )
    }
}
