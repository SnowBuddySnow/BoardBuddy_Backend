package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.NonMemberConversionToken
import com.boardbuddy.boardbuddyserver.event.domain.NonMemberPhoneChallenge
import com.boardbuddy.boardbuddyserver.event.domain.NonMemberPhoneChallengePurpose
import com.boardbuddy.boardbuddyserver.event.domain.NonMemberProfile
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.NonMemberConversionTokenRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.NonMemberPhoneChallengeRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.NonMemberProfileRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.test.util.ReflectionTestUtils
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

class NonMemberEventAndConversionServiceTest {
    private val clock = Clock.fixed(Instant.parse("2027-02-10T01:00:00Z"), ZoneOffset.UTC)
    private val now = LocalDateTime.now(clock)

    private val events: EventRepository = mock()
    private val consentItems: EventConsentItemRepository = mock()
    private val nonMemberProfiles: NonMemberProfileRepository = mock()
    private val nonMemberParticipants: EventNonMemberParticipantRepository = mock()
    private val nonMemberConsents: EventNonMemberConsentRepository = mock()
    private val challenges: NonMemberPhoneChallengeRepository = mock()
    private val conversionTokens: NonMemberConversionTokenRepository = mock()
    private val memberParticipants: EventParticipantRepository = mock()
    private val memberConsents: EventParticipantConsentRepository = mock()
    private val accounts: AccountRepository = mock()
    private val accountProfiles: AccountProfileRepository = mock()
    private val crewMemberships: CrewMembershipRepository = mock()
    private val schools: SchoolRepository = mock()
    private val verifiedPhones: VerifiedPhoneIdentityRepository = mock()
    private val sender: PhoneVerificationSender = mock()
    private val collaboration: EventCrewCollaborationService = mock()
    private val eventService: EventService = mock()

    private val authProps = FoundationAuthProperties().apply {
        jwt.secret = "test-jwt-secret-key-for-unit-tests-123456"
        phoneVerification.codePepper = "test-pepper-123456"
    }
    private val phoneHash = EventGuestPhoneHash(authProps)

    private lateinit var nonMemberService: NonMemberEventService
    private lateinit var conversionService: NonMemberConversionService

    private lateinit var hostCrew: CoreCrew
    private lateinit var coHostCrew: CoreCrew
    private lateinit var openEvent: Event
    private lateinit var levelItem: EventConsentItem

    @BeforeEach
    fun setUp() {
        nonMemberService = NonMemberEventService(
            events, consentItems, nonMemberProfiles, nonMemberParticipants, nonMemberConsents,
            challenges, conversionTokens, memberParticipants, memberConsents, accounts, accountProfiles,
            crewMemberships, schools, verifiedPhones, phoneHash, sender, authProps, collaboration, eventService, clock, mock<SignupPolicyService>()
        )
        conversionService = NonMemberConversionService(
            conversionTokens, nonMemberProfiles, nonMemberParticipants, nonMemberConsents,
            memberParticipants, memberConsents, verifiedPhones, accounts, schools, clock
        )

        hostCrew = CoreCrew(id = 10, name = "한국대 아웃런", crewPinHash = "hash", crewPin = "1234")
        coHostCrew = CoreCrew(id = 20, name = "연세대 엣지라인", crewPinHash = "hash", crewPin = "5678")
        val refGroup = EventOrganizerGroup(id = 1, name = "CrewHosted").also {
            ReflectionTestUtils.setField(it, "publicCode", EventOrganizerGroup.CREW_HOSTED_CODE)
        }
        openEvent = Event(
            id = 100,
            title = "2027 KUSBF 대학 연합 스노보드 대회",
            description = "전체 공개 대학 연합 대회",
            activityType = "EVENT",
            startsAt = now.plusDays(10),
            locationName = "휘닉스파크 슬로프 하단",
            capacity = 60,
            paymentRequired = true,
            participationFee = BigDecimal("35000.00"),
            paymentCurrency = "KRW",
            bankName = "카카오뱅크",
            bankAccountNumber = "3333-01-1234567",
            bankAccountHolder = "한국대아웃런",
            status = EventStatus.OPEN,
            visibilityType = VisibilityType.PUBLIC,
            joinPolicy = JoinPolicy.APPROVAL_REQUIRED,
            createdByUserId = 1,
            organizerGroup = refGroup,
            hostCrew = hostCrew,
            allowNonMemberApplications = true,
            chatUrl = "https://open.kakao.com/o/gTest",
            chatPasscode = "KUSBF27"
        ).also { ReflectionTestUtils.setField(it, "publicCode", "EV-20270220") }

        levelItem = EventConsentItem(
            id = 501,
            event = openEvent,
            category = ConsentCategory.OTHER,
            title = "참가 부문 / 라이딩 레벨",
            content = "희망 참가 부문 또는 레벨을 입력해 주세요.",
            contentHash = "a".repeat(64),
            responseType = ConsentResponseType.TEXT,
            required = false,
            displayOrder = 0,
            documentVersion = 1,
            createdBy = Account(id = 1)
        )
    }

    @Test
    fun previewPublicEventExposesCoHostCrewAndEventConsentItems() {
        whenever(events.findByPublicCode("EV-20270220")).thenReturn(Optional.of(openEvent))
        whenever(collaboration.acceptedCrew(openEvent)).thenReturn(coHostCrew)
        whenever(consentItems.findByEventIdOrderByDisplayOrderAscIdAsc(100)).thenReturn(listOf(levelItem))
        whenever(eventService.getJoinedCount(100)).thenReturn(46L)

        val preview = nonMemberService.previewPublicEvent("ev-20270220")

        assertThat(preview.eventCode).isEqualTo("EV-20270220")
        assertThat(preview.hostCrewName).isEqualTo("한국대 아웃런")
        assertThat(preview.coHostCrewName).isEqualTo("연세대 엣지라인")
        assertThat(preview.allowNonMemberApplications).isTrue()
        assertThat(preview.registrationState).isEqualTo("OPEN")
        assertThat(preview.consentItems).hasSize(1)
        assertThat(preview.consentItems.first().title).isEqualTo("참가 부문 / 라이딩 레벨")
    }

    @Test
    fun nonMemberOtpConfirmDetectsExistingActiveAccountAndApplyCreatesParticipationWithConversionToken() {
        val savedChallenges = mutableMapOf<String, NonMemberPhoneChallenge>()
        var sentCode = ""
        whenever(events.findByPublicCode("EV-20270220")).thenReturn(Optional.of(openEvent))
        whenever(events.findByIdForUpdate(100)).thenReturn(Optional.of(openEvent))
        whenever(challenges.countByPhoneFingerprintAndCreatedAtAfter(any(), any())).thenReturn(0L)
        whenever(challenges.save(any<NonMemberPhoneChallenge>())).thenAnswer { inv ->
            val c = inv.getArgument<NonMemberPhoneChallenge>(0)
            savedChallenges[c.id] = c
            c
        }
        whenever(challenges.findByIdForUpdate(any())).thenAnswer { inv ->
            Optional.ofNullable(savedChallenges[inv.getArgument<String>(0)])
        }
        whenever(challenges.findByProofHash(any())).thenAnswer { inv ->
            val hash = inv.getArgument<String>(0)
            Optional.ofNullable(savedChallenges.values.firstOrNull { it.proofHash == hash })
        }
        whenever(sender.sendVerificationCode(any(), any())).thenAnswer { inv ->
            sentCode = inv.getArgument(1)
        }
        whenever(verifiedPhones.findByNormalizedPhoneNumber("01023456789")).thenReturn(Optional.empty())

        val started = nonMemberService.startApplyPhoneVerification("EV-20270220", "010-2345-6789")
        assertThat(sentCode).hasSize(6)

        val verified = nonMemberService.confirmApplyPhoneVerification("EV-20270220", started.challengeId, sentCode)
        assertThat(verified.existingAccountDetected).isFalse()
        assertThat(verified.proofToken).isNotBlank()

        val school = School(id = 7, name = "고려대학교", active = true)
        whenever(schools.findByIdAndActiveTrue(7)).thenReturn(Optional.of(school))
        whenever(nonMemberProfiles.findByNormalizedPhoneNumber("01023456789")).thenReturn(Optional.empty())
        whenever(nonMemberProfiles.save(any<NonMemberProfile>())).thenAnswer { inv ->
            inv.getArgument<NonMemberProfile>(0).also {
                if (it.id == null) it.id = 301L
                if (it.publicCode == null) ReflectionTestUtils.setField(it, "publicCode", "NM-00000301")
            }
        }
        whenever(nonMemberParticipants.findByEventIdAndNonMemberId(100, 301L)).thenReturn(Optional.empty())
        whenever(eventService.getJoinedCount(100)).thenReturn(46L)
        whenever(consentItems.findByEventIdOrderByDisplayOrderAscIdAsc(100)).thenReturn(listOf(levelItem))
        whenever(nonMemberParticipants.saveAndFlush(any<EventNonMemberParticipant>())).thenAnswer { inv ->
            inv.getArgument<EventNonMemberParticipant>(0).also {
                if (it.id == null) it.id = 401L
                if (it.publicCode == null) ReflectionTestUtils.setField(it, "publicCode", "EG-00000401")
            }
        }
        whenever(nonMemberConsents.save(any<EventNonMemberConsent>())).thenAnswer { it.getArgument<EventNonMemberConsent>(0) }
        whenever(nonMemberConsents.findByParticipantIdOrderByConsentItemDisplayOrderAscConsentItemIdAsc(401L)).thenReturn(
            listOf(
                EventNonMemberConsent(
                    id = 601L,
                    participant = EventNonMemberParticipant(
                        id = 401L, event = openEvent, nonMember = NonMemberProfile(id = 301L, name = "이하린"),
                        declaredSchoolName = "고려대학교", declaredCrewName = "고려대 스노우폭스",
                        status = ParticipantStatus.PENDING, joinedAt = now
                    ),
                    consentItem = levelItem,
                    responseText = "중급",
                    documentVersion = 1,
                    titleSnapshot = levelItem.title,
                    contentSnapshot = levelItem.content,
                    contentHash = levelItem.contentHash,
                    respondedAt = now
                )
            )
        )
        whenever(conversionTokens.save(any<NonMemberConversionToken>())).thenAnswer { it.getArgument<NonMemberConversionToken>(0) }
        whenever(collaboration.acceptedCrew(openEvent)).thenReturn(coHostCrew)

        val receipt = nonMemberService.apply(
            "EV-20270220",
            NonMemberEventService.ApplyCommand(
                proofToken = verified.proofToken,
                phoneNumber = "010-2345-6789",
                name = "이하린",
                schoolId = 7L,
                schoolName = "고려대학교",
                crewName = "고려대 스노우폭스",
                privacyAccepted = true,
                privacyVersion = 1,
                consentResponses = listOf(NonMemberEventService.ConsentResponseInput(501L, null, "중급"))
            )
        )

        assertThat(receipt.receiptCode).isEqualTo("EG-00000401")
        assertThat(receipt.status).isEqualTo(ParticipantStatus.PENDING)
        assertThat(receipt.schoolName).isEqualTo("고려대학교")
        assertThat(receipt.crewName).isEqualTo("고려대 스노우폭스")
        assertThat(receipt.maskedPhone).isEqualTo("***-****-6789")
        assertThat(receipt.conversionToken).isNotBlank()
        assertThat(receipt.chatAccess).isNull() // Hidden until JOINED
        assertThat(receipt.consentAnswers).hasSize(1)
        assertThat(receipt.consentAnswers.first().responseText).isEqualTo("중급")
    }

    @ParameterizedTest
    @ValueSource(strings = ["01023456789", "07023456789", "+827023456789"])
    fun conversionPrefillFormatsSupportedPhoneNumbers(phone: String) {
        val profile = NonMemberProfile(id = 301L, phoneLastDigits = "6789")
        val token = NonMemberConversionToken(
            tokenHash = "ignored", nonMember = profile, normalizedPhoneNumber = phone,
            createdAt = now.minusMinutes(5), expiresAt = now.plusMinutes(55)
        )
        whenever(conversionTokens.findByTokenHash(any())).thenReturn(Optional.of(token))
        whenever(verifiedPhones.findByNormalizedPhoneNumber(phone)).thenReturn(Optional.empty())
        whenever(nonMemberParticipants.findByNonMemberIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(301L))
            .thenReturn(emptyList())

        val prefill = conversionService.prefill(88L, "raw-token")

        assertThat(prefill.phoneNumber).isEqualTo(if (phone.startsWith("010")) "010-2345-6789" else "070-2345-6789")
        assertThat(prefill.maskedPhone).isEqualTo("***-****-6789")
    }

    @Test
    fun studentConversionCarriesOverSamePhoneRequiresReverifyOnChangedPhoneAndMigratesEventHistory() {
        val school = School(id = 7, name = "고려대학교", active = true)
        val profile = NonMemberProfile(
            id = 301L,
            normalizedPhoneNumber = "01023456789",
            phoneLastDigits = "6789",
            phoneVerifiedAt = now.minusMinutes(5),
            name = "이하린",
            affiliatedSchool = school,
            affiliatedSchoolName = "고려대학교",
            affiliatedCrewName = "고려대 스노우폭스"
        )
        val token = NonMemberConversionToken(
            tokenHash = "ignored",
            nonMember = profile,
            normalizedPhoneNumber = "01023456789",
            createdAt = now.minusMinutes(5),
            expiresAt = now.plusMinutes(55)
        )
        val pendingAccount = Account(id = 88L, status = AccountStatus.PENDING_PROFILE)
        val nmParticipation = EventNonMemberParticipant(
            id = 401L,
            event = openEvent,
            nonMember = profile,
            declaredSchoolName = "고려대학교",
            declaredCrewName = "고려대 스노우폭스",
            status = ParticipantStatus.JOINED,
            paymentStatus = PaymentStatus.PAID,
            managerMemo = "외부 크루 초청 확인",
            joinedAt = now.minusMinutes(5)
        ).also { ReflectionTestUtils.setField(it, "publicCode", "EG-00000401") }
        val nmConsent = EventNonMemberConsent(
            id = 601L,
            participant = nmParticipation,
            consentItem = levelItem,
            responseText = "중급",
            documentVersion = 1,
            titleSnapshot = levelItem.title,
            contentSnapshot = levelItem.content,
            contentHash = levelItem.contentHash,
            respondedAt = now.minusMinutes(5)
        )

        whenever(conversionTokens.findByTokenHash(any())).thenReturn(Optional.of(token))
        whenever(conversionTokens.findByTokenHashForUpdate(any())).thenReturn(Optional.of(token))
        whenever(verifiedPhones.findByNormalizedPhoneNumber("01023456789")).thenReturn(Optional.empty())
        whenever(verifiedPhones.findByAccountId(88L)).thenReturn(Optional.empty())
        whenever(nonMemberProfiles.findByIdForUpdate(301L)).thenReturn(Optional.of(profile))
        whenever(nonMemberParticipants.findByNonMemberIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(301L))
            .thenReturn(listOf(nmParticipation))
        whenever(memberParticipants.findByEventIdAndAccountId(100L, 88L)).thenReturn(Optional.empty())
        whenever(memberParticipants.saveAndFlush(any<EventParticipant>())).thenAnswer { inv ->
            inv.getArgument<EventParticipant>(0).apply { id = 901L }
        }
        whenever(nonMemberConsents.findByParticipantIdOrderByConsentItemDisplayOrderAscConsentItemIdAsc(401L))
            .thenReturn(listOf(nmConsent))

        // 1. Prefill returns school, verified phone, and external crew hint
        val prefill = conversionService.prefill(88L, "raw-token")
        assertThat(prefill.name).isEqualTo("이하린")
        assertThat(prefill.phoneNumber).isEqualTo("010-2345-6789")
        assertThat(prefill.schoolId).isEqualTo(7L)
        assertThat(prefill.crewName).isEqualTo("고려대 스노우폭스")
        assertThat(prefill.linkedEventCount).isEqualTo(1)

        // 2. Changing phone number without fresh SMS verification is rejected
        assertThrows<IllegalStateException> {
            conversionService.verifyPhoneForSignupConversion("raw-token", pendingAccount, "01099998888", true)
        }

        // 3. Keeping verified phone auto-registers VerifiedPhoneIdentity & migrates participation + consents
        val verifiedToken = conversionService.verifyPhoneForSignupConversion("raw-token", pendingAccount, "01023456789", true)
        verify(verifiedPhones).save(any<VerifiedPhoneIdentity>())

        val migrated = conversionService.finalizeSignupConversion(verifiedToken, pendingAccount)
        assertThat(migrated).isEqualTo(1)

        val participantCaptor = argumentCaptor<EventParticipant>()
        verify(memberParticipants).saveAndFlush(participantCaptor.capture())
        assertThat(participantCaptor.firstValue.declaredSchoolName).isEqualTo("고려대학교")
        assertThat(participantCaptor.firstValue.declaredCrewName).isEqualTo("고려대 스노우폭스")
        assertThat(participantCaptor.firstValue.convertedFromNonMemberId).isEqualTo(301L)
        assertThat(participantCaptor.firstValue.paymentStatus).isEqualTo(PaymentStatus.PAID)
        assertThat(participantCaptor.firstValue.managerMemo).isEqualTo("외부 크루 초청 확인")

        verify(memberConsents).save(any<EventParticipantConsent>())
        assertThat(profile.convertedAccount).isSameAs(pendingAccount)
        assertThat(nmParticipation.convertedParticipant?.id).isEqualTo(901L)
        assertThat(token.consumedAt).isNotNull()
    }
}
