package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventPlanningMode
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
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.Locale
import java.util.UUID

@Service
class NonMemberEventService(
    private val events: EventRepository,
    private val consentItems: EventConsentItemRepository,
    private val nonMemberProfiles: NonMemberProfileRepository,
    private val nonMemberParticipants: EventNonMemberParticipantRepository,
    private val nonMemberConsents: EventNonMemberConsentRepository,
    private val challenges: NonMemberPhoneChallengeRepository,
    private val conversionTokens: NonMemberConversionTokenRepository,
    private val memberParticipants: EventParticipantRepository,
    private val memberConsents: EventParticipantConsentRepository,
    private val accounts: AccountRepository,
    private val accountProfiles: AccountProfileRepository,
    private val crewMemberships: CrewMembershipRepository,
    private val schools: SchoolRepository,
    private val verifiedPhones: VerifiedPhoneIdentityRepository,
    private val phoneHash: EventGuestPhoneHash,
    private val sender: PhoneVerificationSender,
    private val authProperties: FoundationAuthProperties,
    private val collaboration: EventCrewCollaborationService,
    private val eventService: EventService,
    private val clock: Clock,
    private val signupPolicyService: SignupPolicyService,
    private val admission: ApplicationAdmissionService? = null
) {
    private val random = SecureRandom()

    @Transactional(readOnly = true)
    fun previewPublicEvent(eventCode: String): PublicEventPreview {
        val event = findPublicEvent(eventCode)
        val coHost = collaboration.acceptedCrew(event)
        val items = consentItems.findByEventIdOrderByDisplayOrderAscIdAsc(event.id!!)
        return PublicEventPreview(
            id = event.id!!,
            eventCode = event.publicCode ?: eventCode.trim().uppercase(Locale.ROOT),
            title = event.title,
            description = event.description,
            activityType = event.activityType,
            planningMode = event.planningMode,
            applicationStartsAt = event.applicationStartsAt,
            startsAt = event.startsAt,
            endsAt = event.endsAt,
            locationName = event.locationName,
            locationAddress = event.locationAddress,
            capacity = event.capacity,
            capacityLimited = event.capacityLimited,
            joinedCount = eventService.getJoinedCount(event.id!!),
            hostCrewName = event.resolvedHostCrew?.name ?: event.legacyOrganizerGroup?.name,
            coHostCrewName = coHost?.name,
            visibilityType = event.visibilityType,
            joinPolicy = event.joinPolicy,
            status = event.status,
            paymentRequired = event.isPaymentRequired(),
            participationFee = event.participationFee,
            paymentCurrency = event.paymentCurrency,
            paymentDeadlineAt = event.paymentDeadlineAt,
            allowNonMemberApplications = event.allowNonMemberApplications,
            registrationState = registrationState(event),
            consentItems = items.map(::consentItemView),
            consentRevision = consentRevision(items)
        )
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun startApplyPhoneVerification(eventCode: String, phoneNumber: String): PhoneVerificationService.ChallengeStarted {
        val event = findPublicEvent(eventCode)
        requireNonMemberPreparationAllowed(event)
        return createPhoneChallenge(event.id!!, NonMemberPhoneChallengePurpose.EVENT_APPLY, null, phoneNumber)
    }

    @Transactional(noRollbackFor = [ResponseStatusException::class])
    fun confirmApplyPhoneVerification(
        eventCode: String,
        challengeId: String,
        code: String
    ): PhoneVerifiedResult {
        val event = findPublicEvent(eventCode)
        val challenge = confirmPhoneChallenge(challengeId, code, event.id!!, NonMemberPhoneChallengePurpose.EVENT_APPLY, null)
        val proofToken = issueProof(challenge)
        val existingAccount = verifiedPhones.findByNormalizedPhoneNumber(challenge.normalizedPhoneNumber)
            .map { it.account.isActive() }
            .orElse(false)
        return PhoneVerifiedResult(
            proofToken = proofToken,
            expiresInSeconds = PROOF_TTL_SECONDS,
            existingAccountDetected = existingAccount
        )
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun admissionStatus(eventCode: String, proofToken: String, action: ApplicationAdmissionService.Action): ApplicationAdmissionService.View {
        val event = findPublicEvent(eventCode)
        val proof = verifiedProof(proofToken, NonMemberPhoneChallengePurpose.EVENT_APPLY, event.id!!)
        if (action != ApplicationAdmissionService.Action.LEAVE) {
            signupPolicyService.requirePhoneAllowed(proof.normalizedPhoneNumber)
            // Verified guests may wait before opening; their order is shuffled at the opening instant.
            requireNonMemberPreparationAllowed(event)
        }
        val opensAt = event.applicationStartsAt?.takeIf { now().isBefore(it) }?.atZone(clock.zone)?.toInstant()?.toEpochMilli()
        val view = checkNotNull(admission).update(ApplicationAdmissionService.eventScope(event.id!!),
            ApplicationAdmissionService.phonePrincipal(phoneHash.lookup(proof.normalizedPhoneNumber)), action, opensAt)
        // A long queue must not outlast the proof of someone who is actively waiting.
        if (view.status in ApplicationAdmissionService.LIVE) {
            val extended = now().plusSeconds(PROOF_TTL_SECONDS)
            if (proof.proofExpiresAt!!.isBefore(extended)) proof.proofExpiresAt = extended
        }
        return view
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun apply(eventCode: String, command: ApplyCommand): NonMemberReceiptView {
        val event = lockPublicEvent(eventCode)
        val proof = verifiedProof(command.proofToken, NonMemberPhoneChallengePurpose.EVENT_APPLY, event.id!!)
        val normalizedPhone = PhoneVerificationService.normalizeKoreanMobile(command.phoneNumber)
        signupPolicyService.requirePhoneAllowed(normalizedPhone)
        if (proof.normalizedPhoneNumber != normalizedPhone) {
            throw ForbiddenException("A fresh phone verification is required")
        }
        require(command.privacyAccepted && command.privacyVersion in PRIVACY_VERSIONS) {
            "Privacy consent is required"
        }
        require(command.privacyVersion < SEPARATE_PROVISION_VERSION || command.thirdPartyAccepted) {
            "행사 운영진에게 개인정보를 제공하는 데 동의해 주세요."
        }

        val name = requiredText(command.name, "Name is required")
        val schoolName = requiredText(command.schoolName, "Affiliated school is required")
        val crewName = requiredText(command.crewName, "Affiliated crew is required")
        val matchedSchool = command.schoolId?.let { id ->
            schools.findByIdAndActiveTrue(id).orElse(null)
        }

        // Check existing active member application for the same verified phone
        val existingAccount = verifiedPhones.findByNormalizedPhoneNumber(normalizedPhone).orElse(null)?.account
        if (existingAccount != null && memberParticipants.existsByEventIdAndAccountIdAndStatusIn(
                event.id!!,
                existingAccount.id!!,
                BLOCKING_MEMBER_STATUSES
            )
        ) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "A member application already exists for this phone number")
        }

        val fingerprint = phoneHash.lookup(normalizedPhone)
        val lastDigits = normalizedPhone.takeLast(4)
        val now = now()
        val profile = nonMemberProfiles.findByNormalizedPhoneNumber(normalizedPhone)
            .map { existing ->
                existing.name = name
                existing.affiliatedSchool = matchedSchool ?: existing.affiliatedSchool
                existing.affiliatedSchoolName = schoolName
                existing.affiliatedCrewName = crewName
                existing.phoneFingerprint = fingerprint
                existing.phoneLastDigits = lastDigits
                existing.phoneVerifiedAt = now
                existing.redactedAt = null
                nonMemberProfiles.save(existing)
            }
            .orElseGet {
                nonMemberProfiles.save(
                    NonMemberProfile(
                        normalizedPhoneNumber = normalizedPhone,
                        phoneFingerprint = fingerprint,
                        phoneLastDigits = lastDigits,
                        phoneVerifiedAt = now,
                        name = name,
                        affiliatedSchool = matchedSchool,
                        affiliatedSchoolName = schoolName,
                        affiliatedCrewName = crewName
                    )
                )
            }

        val existingParticipation = nonMemberParticipants.findByEventIdAndNonMemberId(event.id!!, profile.id!!).orElse(null)
        if (existingParticipation != null && existingParticipation.convertedParticipant == null &&
            existingParticipation.status in EventNonMemberParticipant.ACTIVE_STATUSES
        ) {
            return receiptView(existingParticipation, issueConversionToken(profile, normalizedPhone))
        }
        if (existingParticipation != null && existingParticipation.status == ParticipantStatus.REMOVED) {
            throw ForbiddenException("You have been removed from this event")
        }

        requireNonMemberApplicationsOpen(event)
        admission?.requireTicket(ApplicationAdmissionService.eventScope(event.id!!),
            ApplicationAdmissionService.phonePrincipal(phoneHash.lookup(normalizedPhone)), command.admissionTicket)
        requireAvailableCapacity(event)

        val eventItems = consentItems.findByEventIdOrderByDisplayOrderAscIdAsc(event.id!!)
        if (command.consentRevision != null && command.consentRevision != consentRevision(eventItems)) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event consent changed; reload and review the current questions")
        }
        val validatedConsents = validateConsentResponses(eventItems, command.consentResponses)

        val initialStatus = if (event.joinPolicy == JoinPolicy.APPROVAL_REQUIRED) {
            ParticipantStatus.PENDING
        } else {
            ParticipantStatus.JOINED
        }

        val participation = if (existingParticipation != null && existingParticipation.convertedParticipant == null) {
            existingParticipation.declaredSchoolName = schoolName
            existingParticipation.declaredCrewName = crewName
            existingParticipation.status = initialStatus
            existingParticipation.cancelledAt = null
            existingParticipation.cancellationReason = null
            existingParticipation.joinedAt = now
            existingParticipation.privacyVersion = command.privacyVersion
            if (initialStatus == ParticipantStatus.JOINED) {
                existingParticipation.initializePaymentStatus(event.isPaymentRequired())
            }
            val saved = nonMemberParticipants.save(existingParticipation)
            nonMemberConsents.deleteByParticipantId(saved.id!!)
            // Hibernate writes inserts before deletes, so the old answers must be gone before the new ones.
            nonMemberConsents.flush()
            saved
        } else {
            val created = EventNonMemberParticipant(
                event = event,
                nonMember = profile,
                declaredSchoolName = schoolName,
                declaredCrewName = crewName,
                status = initialStatus,
                privacyVersion = command.privacyVersion,
                joinedAt = now
            )
            if (initialStatus == ParticipantStatus.JOINED) {
                created.initializePaymentStatus(event.isPaymentRequired())
            }
            nonMemberParticipants.saveAndFlush(created)
        }

        validatedConsents.forEach { (item, response) ->
            nonMemberConsents.save(
                EventNonMemberConsent(
                    participant = participation,
                    consentItem = item,
                    agreed = response.agreed,
                    responseText = response.responseText?.trim()?.takeIf { it.isNotEmpty() },
                    documentVersion = item.documentVersion,
                    titleSnapshot = item.title,
                    contentSnapshot = item.content,
                    contentHash = item.contentHash,
                    respondedAt = now
                )
            )
        }

        val conversionToken = if (profile.convertedAccount == null) {
            issueConversionToken(profile, normalizedPhone)
        } else {
            null
        }
        return receiptView(participation, conversionToken)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun startLookupPhoneVerification(receiptCode: String, phoneNumber: String): PhoneVerificationService.ChallengeStarted {
        val code = receiptCode.trim().uppercase(Locale.ROOT)
        val normalized = PhoneVerificationService.normalizeKoreanMobile(phoneNumber)
        val participation = nonMemberParticipants.findByPublicCode(code)
            .filter { it.convertedParticipant == null && it.nonMember.normalizedPhoneNumber == normalized }
            .orElseThrow { ResourceNotFoundException("Non-member application not found") }
        return createPhoneChallenge(participation.event.id!!, NonMemberPhoneChallengePurpose.EVENT_LOOKUP, code, normalized)
    }

    @Transactional(noRollbackFor = [ResponseStatusException::class])
    fun confirmLookupPhoneVerification(
        receiptCode: String,
        challengeId: String,
        code: String
    ): LookupVerifiedResult {
        val normalizedCode = receiptCode.trim().uppercase(Locale.ROOT)
        val participation = nonMemberParticipants.findByPublicCode(normalizedCode)
            .filter { it.convertedParticipant == null }
            .orElseThrow { ResourceNotFoundException("Non-member application not found") }
        val challenge = confirmPhoneChallenge(
            challengeId,
            code,
            participation.event.id!!,
            NonMemberPhoneChallengePurpose.EVENT_LOOKUP,
            normalizedCode
        )
        val proofToken = issueProof(challenge)
        val conversionToken = if (participation.nonMember.convertedAccount == null && participation.nonMember.normalizedPhoneNumber != null) {
            issueConversionToken(participation.nonMember, participation.nonMember.normalizedPhoneNumber!!)
        } else {
            null
        }
        return LookupVerifiedResult(
            proofToken = proofToken,
            expiresInSeconds = PROOF_TTL_SECONDS,
            receipt = receiptView(participation, conversionToken)
        )
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancelApplication(receiptCode: String, proofToken: String): NonMemberReceiptView {
        val normalizedCode = receiptCode.trim().uppercase(Locale.ROOT)
        val proof = verifiedProof(proofToken, null, null)
        val participation = nonMemberParticipants.findByPublicCode(normalizedCode)
            .filter { it.convertedParticipant == null }
            .orElseThrow { ResourceNotFoundException("Non-member application not found") }
        if (participation.event.id != proof.eventId ||
            participation.nonMember.normalizedPhoneNumber != proof.normalizedPhoneNumber ||
            (proof.receiptCode != null && proof.receiptCode != normalizedCode)
        ) {
            throw ForbiddenException("A fresh phone verification is required")
        }
        events.findByIdForUpdate(participation.event.id!!).orElseThrow { ResourceNotFoundException("Event not found") }
        val locked = nonMemberParticipants.findByEventIdAndPublicCodeForUpdate(participation.event.id!!, normalizedCode)
            .orElseThrow { ResourceNotFoundException("Non-member application not found") }
        if (locked.status == ParticipantStatus.CANCELLED) {
            return receiptView(locked, null)
        }
        if (!canCancel(locked, locked.event)) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "This application can no longer be cancelled")
        }
        locked.cancel(now())
        val saved = nonMemberParticipants.save(locked)
        return receiptView(saved, null)
    }

    // --- Unified Manager Roster & Non-Member Management ---

    @Transactional(readOnly = true)
    fun unifiedRoster(accountId: Long, eventId: Long): List<UnifiedRosterItem> {
        val user = accounts.findById(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        val event = events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        if (!eventService.canViewEventDashboard(user, event)) {
            throw ForbiddenException("You do not have permission to view participants")
        }

        val members = memberParticipants.findByEventId(eventId)
        val memberAccountIds = members.map { it.account.id!! }.distinct()
        val profilesByAccountId = if (memberAccountIds.isEmpty()) emptyMap() else {
            accountProfiles.findByAccountIdIn(memberAccountIds).associateBy { it.accountId!! }
        }
        val activeCrewsByAccountId = if (memberAccountIds.isEmpty()) emptyMap() else {
            crewMemberships.findAllByAccountIdInAndStatus(memberAccountIds, CrewMembershipStatus.ACTIVE)
                .associateBy({ it.account.id!! }, { it.crew.name })
        }
        val memberConsentsByParticipantId = if (members.isEmpty()) emptyMap() else {
            memberConsents.findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(eventId)
                .groupBy { it.participant.id!! }
        }

        val nonMembers = nonMemberParticipants.findByEventIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(eventId)
        val nonMemberConsentsByParticipantId = if (nonMembers.isEmpty()) emptyMap() else {
            nonMemberConsents.findByParticipantIdIn(nonMembers.mapNotNull { it.id })
                .groupBy { it.participant.id!! }
        }

        val now = now()
        val memberRows = members.map { p ->
            val profile = profilesByAccountId[p.account.id]
            val consents = memberConsentsByParticipantId[p.id].orEmpty().map { c ->
                ConsentAnswerPrivacy.rosterSummary(c.consentItem, c.agreed, c.responseText)
            }
            UnifiedRosterItem(
                participantType = "MEMBER",
                participantKey = "M-${p.id}",
                participantId = p.id!!,
                userId = p.account.id,
                receiptCode = p.publicCode,
                name = profile?.displayName ?: "이름 없음",
                schoolName = p.declaredSchoolName ?: profile?.school?.name,
                crewName = p.declaredCrewName ?: activeCrewsByAccountId[p.account.id],
                studentNumber = profile?.studentNumber,
                maskedPhone = null,
                convertedFromNonMember = p.convertedFromNonMemberId != null,
                status = p.status,
                paymentStatus = p.paymentStatus,
                managerMemo = p.managerMemo,
                joinedAt = p.joinedAt,
                consentAnswers = consents,
                canApprove = p.status == ParticipantStatus.PENDING && event.status != EventStatus.CANCELLED,
                canRemove = p.status in listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING) && event.status != EventStatus.CANCELLED
            )
        }

        val nonMemberRows = nonMembers.map { nm ->
            val consents = nonMemberConsentsByParticipantId[nm.id].orEmpty().map { c ->
                ConsentAnswerPrivacy.rosterSummary(c.consentItem, c.agreed, c.responseText)
            }
            UnifiedRosterItem(
                participantType = "NON_MEMBER",
                participantKey = "NM-${nm.publicCode}",
                participantId = nm.id!!,
                userId = null,
                receiptCode = nm.publicCode,
                name = nm.nonMember.name ?: "보관 기간 종료",
                schoolName = nm.declaredSchoolName,
                crewName = nm.declaredCrewName,
                studentNumber = null,
                maskedPhone = nm.nonMember.maskedPhone(),
                convertedFromNonMember = false,
                status = nm.status,
                paymentStatus = nm.paymentStatus,
                managerMemo = nm.managerMemo,
                joinedAt = nm.joinedAt,
                consentAnswers = consents,
                canApprove = nm.status == ParticipantStatus.PENDING && event.status != EventStatus.CANCELLED && now.isBefore(event.startsAt),
                canRemove = nm.status in EventNonMemberParticipant.ACTIVE_STATUSES && event.status != EventStatus.CANCELLED
            )
        }

        return (memberRows + nonMemberRows).sortedBy { it.joinedAt }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateNonMemberStatus(
        accountId: Long,
        eventId: Long,
        receiptCode: String,
        target: ParticipantStatus
    ): UnifiedRosterItem {
        val user = accounts.findById(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        val event = events.findByIdForUpdate(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        if (!eventService.canEditEvent(user, event)) {
            throw ForbiddenException("You do not have permission to manage participants")
        }
        val normalizedCode = receiptCode.trim().uppercase(Locale.ROOT)
        val nm = nonMemberParticipants.findByEventIdAndPublicCodeForUpdate(eventId, normalizedCode)
            .filter { it.convertedParticipant == null }
            .orElseThrow { ResourceNotFoundException("Non-member participant not found") }

        if (nm.status != target) {
            check(event.status != EventStatus.CANCELLED) { "Event is cancelled" }
            when (target) {
                ParticipantStatus.JOINED -> {
                    check(nm.status == ParticipantStatus.PENDING && now().isBefore(event.startsAt)) { "Approval is closed" }
                    requireAvailableCapacity(event)
                    nm.status = ParticipantStatus.JOINED
                    nm.initializePaymentStatus(event.isPaymentRequired())
                }
                ParticipantStatus.REMOVED -> {
                    check(nm.status in EventNonMemberParticipant.ACTIVE_STATUSES) { "Participant is no longer active" }
                    nm.status = ParticipantStatus.REMOVED
                }
                ParticipantStatus.PENDING -> {
                    check(nm.status == ParticipantStatus.REMOVED) { "Only removed participants can return to pending" }
                    nm.status = ParticipantStatus.PENDING
                }
                else -> throw IllegalArgumentException("Unsupported status transition: $target")
            }
            nonMemberParticipants.save(nm)
        }
        return toNonMemberRosterItem(nm, event)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateNonMemberManagement(
        accountId: Long,
        eventId: Long,
        receiptCode: String,
        paymentStatus: PaymentStatus?,
        managerMemo: String?
    ): UnifiedRosterItem {
        val user = accounts.findById(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        val event = events.findByIdForUpdate(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        if (!eventService.canEditEvent(user, event)) {
            throw ForbiddenException("You do not have permission to manage participants")
        }
        val normalizedCode = receiptCode.trim().uppercase(Locale.ROOT)
        val nm = nonMemberParticipants.findByEventIdAndPublicCodeForUpdate(eventId, normalizedCode)
            .filter { it.convertedParticipant == null }
            .orElseThrow { ResourceNotFoundException("Non-member participant not found") }
        nm.updateManagementDetails(paymentStatus, managerMemo)
        nonMemberParticipants.save(nm)
        return toNonMemberRosterItem(nm, event)
    }

    // --- Internal Helpers ---

    private fun createPhoneChallenge(
        eventId: Long,
        purpose: NonMemberPhoneChallengePurpose,
        receiptCode: String?,
        phoneNumber: String
    ): PhoneVerificationService.ChallengeStarted {
        val normalized = PhoneVerificationService.normalizeKoreanMobile(phoneNumber)
        if (purpose == NonMemberPhoneChallengePurpose.EVENT_APPLY) signupPolicyService.requirePhoneAllowed(normalized)
        val fingerprint = phoneHash.lookup(normalized)
        val now = now()
        val props = authProperties.phoneVerification
        if (challenges.countByPhoneFingerprintAndCreatedAtAfter(fingerprint, now.minusDays(1)) >= props.maxRequestsPerDay) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Phone verification daily limit exceeded")
        }
        if (props.minRequestIntervalSeconds > 0 &&
            challenges.countByPhoneFingerprintAndCreatedAtAfter(fingerprint, now.minusSeconds(props.minRequestIntervalSeconds.toLong())) > 0
        ) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Please wait before requesting another code")
        }
        val id = UUID.randomUUID().toString()
        val code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000))
        val ttl = props.codeTtlSeconds
        challenges.save(
            NonMemberPhoneChallenge(
                id = id,
                eventId = eventId,
                purpose = purpose,
                receiptCode = receiptCode,
                normalizedPhoneNumber = normalized,
                phoneFingerprint = fingerprint,
                codeHash = phoneHash.code(id, code),
                createdAt = now,
                expiresAt = now.plusSeconds(ttl)
            )
        )
        sender.sendVerificationCode(normalized, code)
        return PhoneVerificationService.ChallengeStarted(id, ttl, props.minRequestIntervalSeconds)
    }

    private fun confirmPhoneChallenge(
        challengeId: String,
        code: String,
        eventId: Long,
        purpose: NonMemberPhoneChallengePurpose,
        receiptCode: String?
    ): NonMemberPhoneChallenge {
        val challenge = challenges.findByIdForUpdate(challengeId)
            .orElseThrow { ResponseStatusException(HttpStatus.BAD_REQUEST, "Verification challenge not found") }
        val now = now()
        if (challenge.eventId != eventId || challenge.purpose != purpose ||
            (receiptCode != null && challenge.receiptCode != receiptCode) ||
            challenge.codeHash == null || !challenge.expiresAt.isAfter(now) ||
            challenge.failedAttempts >= authProperties.phoneVerification.maxAttempts
        ) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Verification code is invalid or expired")
        }
        val expected = challenge.codeHash!!.toByteArray(StandardCharsets.US_ASCII)
        val actual = phoneHash.code(challengeId, code.trim()).toByteArray(StandardCharsets.US_ASCII)
        if (!MessageDigest.isEqual(expected, actual)) {
            challenge.failedAttempts += 1
            challenges.save(challenge)
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid verification code")
        }
        return challenge
    }

    private fun issueProof(challenge: NonMemberPhoneChallenge): String {
        val raw = randomToken()
        challenge.codeHash = null
        challenge.proofHash = sha256(raw)
        challenge.proofExpiresAt = now().plusSeconds(PROOF_TTL_SECONDS)
        challenges.save(challenge)
        return raw
    }

    private fun verifiedProof(
        proofToken: String,
        expectedPurpose: NonMemberPhoneChallengePurpose?,
        expectedEventId: Long?
    ): NonMemberPhoneChallenge {
        val challenge = challenges.findByProofHash(sha256(proofToken))
            .orElseThrow { ForbiddenException("A fresh phone verification is required") }
        if (challenge.proofExpiresAt == null || !challenge.proofExpiresAt!!.isAfter(now())) {
            throw ForbiddenException("Phone verification has expired")
        }
        if (expectedPurpose != null && challenge.purpose != expectedPurpose) {
            throw ForbiddenException("Phone verification scope mismatch")
        }
        if (expectedEventId != null && challenge.eventId != expectedEventId) {
            throw ForbiddenException("Phone verification event mismatch")
        }
        return challenge
    }

    private fun issueConversionToken(profile: NonMemberProfile, normalizedPhone: String): String {
        val raw = randomToken()
        val now = now()
        conversionTokens.save(
            NonMemberConversionToken(
                tokenHash = sha256(raw),
                nonMember = profile,
                normalizedPhoneNumber = normalizedPhone,
                createdAt = now,
                expiresAt = now.plusSeconds(CONVERSION_TOKEN_TTL_SECONDS)
            )
        )
        return raw
    }

    private fun validateConsentResponses(
        items: List<EventConsentItem>,
        responses: List<ConsentResponseInput>
    ): List<Pair<EventConsentItem, ConsentResponseInput>> {
        if (items.isEmpty()) return emptyList()
        val byItemId = responses.associateBy { it.consentItemId }
        val result = mutableListOf<Pair<EventConsentItem, ConsentResponseInput>>()
        for (item in items) {
            val response = byItemId[item.id!!]
            if (response != null && ((response.documentVersion != null && response.documentVersion != item.documentVersion) ||
                    (response.contentHash != null && response.contentHash != item.contentHash))) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Event consent changed; reload and review the current questions")
            }
            if (item.responseType == ConsentResponseType.INFORMATION) continue
            if (item.required) {
                requireNotNull(response) { "Required event question is missing: ${item.title}" }
                if (item.responseType == ConsentResponseType.CHECKBOX) {
                    require(response.agreed == true) { "Required consent must be accepted: ${item.title}" }
                } else {
                    require(!response.responseText.isNullOrBlank()) { "Required response is missing: ${item.title}" }
                }
            }
            if (response != null) {
                val hasValue = response.agreed != null || !response.responseText.isNullOrBlank()
                if (hasValue) result.add(item to response)
            }
        }
        // Same rule as members: health answers need the separate sensitive-information consent.
        // An untouched health checkbox arrives as false and says nothing about the applicant.
        val answersSensitive = result.any { (item, response) ->
            ConsentAnswerPrivacy.needsSensitiveConsent(item) &&
                (response.agreed == true || !response.responseText.isNullOrBlank())
        }
        val consented = result.any { (item, response) ->
            ConsentAnswerPrivacy.isSensitiveConsent(item) && response.agreed == true
        }
        require(!answersSensitive || consented) { ConsentAnswerPrivacy.SENSITIVE_CONSENT_REQUIRED }
        return if (consented) result else result.filterNot { (item, _) -> ConsentAnswerPrivacy.needsSensitiveConsent(item) }
    }

    private fun findPublicEvent(eventCode: String): Event {
        val normalized = eventCode.trim().uppercase(Locale.ROOT)
        val event = events.findByPublicCode(normalized)
            .orElseThrow { ResourceNotFoundException("Event not found") }
        if (event.status == EventStatus.DRAFT ||
            event.visibilityType !in setOf(VisibilityType.PUBLIC, VisibilityType.LINK_ONLY)
        ) {
            throw ResourceNotFoundException("Event not found")
        }
        return event
    }

    private fun lockPublicEvent(eventCode: String): Event {
        val found = findPublicEvent(eventCode)
        return events.findByIdForUpdate(found.id!!)
            .orElseThrow { ResourceNotFoundException("Event not found") }
    }

    private fun requireNonMemberPreparationAllowed(event: Event) {
        if (!event.allowNonMemberApplications || event.joinPolicy == JoinPolicy.INVITE_ONLY || registrationState(event) == "CLOSED") {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Non-member preparation is not available")
        }
    }

    private fun requireNonMemberApplicationsOpen(event: Event) {
        if (!event.allowNonMemberApplications || event.joinPolicy == JoinPolicy.INVITE_ONLY) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Non-member applications are not enabled for this event")
        }
        val state = registrationState(event)
        if (state != "OPEN") {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event applications are currently $state")
        }
    }

    private fun requireAvailableCapacity(event: Event) {
        if (event.capacityLimited && eventService.getJoinedCount(event.id!!) >= event.capacity) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event capacity exceeded")
        }
    }

    private fun registrationState(event: Event): String {
        val now = now()
        if (event.status != EventStatus.OPEN || !now.isBefore(event.startsAt)) return "CLOSED"
        if (event.isPaymentRequired() && event.paymentDeadlineAt != null && !now.isBefore(event.paymentDeadlineAt)) return "CLOSED"
        if (event.applicationStartsAt != null && now.isBefore(event.applicationStartsAt)) return "UPCOMING"
        return "OPEN"
    }

    private fun canCancel(participation: EventNonMemberParticipant, event: Event): Boolean =
        participation.status in EventNonMemberParticipant.ACTIVE_STATUSES &&
            event.status != EventStatus.CANCELLED &&
            now().isBefore(event.startsAt)

    private fun toNonMemberRosterItem(nm: EventNonMemberParticipant, event: Event): UnifiedRosterItem {
        val consents = nonMemberConsents.findByParticipantIdOrderByConsentItemDisplayOrderAscConsentItemIdAsc(nm.id!!)
            .map { ConsentAnswerPrivacy.rosterSummary(it.consentItem, it.agreed, it.responseText) }
        return UnifiedRosterItem(
            participantType = "NON_MEMBER",
            participantKey = "NM-${nm.publicCode}",
            participantId = nm.id!!,
            userId = null,
            receiptCode = nm.publicCode,
            name = nm.nonMember.name ?: "보관 기간 종료",
            schoolName = nm.declaredSchoolName,
            crewName = nm.declaredCrewName,
            studentNumber = null,
            maskedPhone = nm.nonMember.maskedPhone(),
            convertedFromNonMember = false,
            status = nm.status,
            paymentStatus = nm.paymentStatus,
            managerMemo = nm.managerMemo,
            joinedAt = nm.joinedAt,
            consentAnswers = consents,
            canApprove = nm.status == ParticipantStatus.PENDING && event.status != EventStatus.CANCELLED && now().isBefore(event.startsAt),
            canRemove = nm.status in EventNonMemberParticipant.ACTIVE_STATUSES && event.status != EventStatus.CANCELLED
        )
    }

    private fun receiptView(participation: EventNonMemberParticipant, conversionToken: String?): NonMemberReceiptView {
        val event = participation.event
        val coHost = collaboration.acceptedCrew(event)
        val answers = nonMemberConsents.findByParticipantIdOrderByConsentItemDisplayOrderAscConsentItemIdAsc(participation.id!!)
            .map { ConsentSummary(it.consentItem.id!!, it.consentItem.title, it.agreed, it.responseText) }
        val chatAccess = if (participation.status == ParticipantStatus.JOINED && !event.chatUrl.isNullOrBlank()) {
            ChatAccessView(event.chatUrl, event.chatPasscode, event.chatInstructions)
        } else {
            null
        }
        val paymentInfo = if (participation.status == ParticipantStatus.JOINED && event.isPaymentRequired()) {
            PaymentInfoView(
                participationFee = event.participationFee,
                paymentCurrency = event.paymentCurrency,
                bankName = event.bankName,
                bankAccountNumber = event.bankAccountNumber,
                bankAccountHolder = event.bankAccountHolder,
                paymentDeadlineAt = event.paymentDeadlineAt,
                paymentInstructions = event.paymentInstructions
            )
        } else {
            null
        }
        return NonMemberReceiptView(
            receiptCode = checkNotNull(participation.publicCode),
            eventCode = checkNotNull(event.publicCode),
            eventTitle = event.title,
            startsAt = event.startsAt,
            endsAt = event.endsAt,
            locationName = event.locationName,
            hostCrewName = event.resolvedHostCrew?.name ?: event.legacyOrganizerGroup?.name,
            coHostCrewName = coHost?.name,
            name = participation.nonMember.name,
            schoolName = participation.declaredSchoolName,
            crewName = participation.declaredCrewName,
            maskedPhone = participation.nonMember.maskedPhone(),
            status = participation.status,
            paymentRequired = event.isPaymentRequired(),
            paymentStatus = participation.paymentStatus,
            paymentInfo = paymentInfo,
            chatAccess = chatAccess,
            consentAnswers = answers,
            appliedAt = participation.joinedAt,
            canCancel = canCancel(participation, event),
            eventCancelled = event.status == EventStatus.CANCELLED,
            alreadyConverted = participation.nonMember.convertedAccount != null,
            conversionToken = conversionToken
        )
    }

    private fun consentRevision(items: List<EventConsentItem>): String = sha256(items.joinToString("|") {
        "${it.id}:${it.documentVersion}:${it.contentHash}:${it.required}:${it.responseType}:${it.displayOrder}"
    })

    private fun consentItemView(item: EventConsentItem) = PublicConsentItem(
        id = item.id!!,
        category = item.category,
        title = item.title,
        content = item.content,
        contentHash = item.contentHash,
        responseType = item.responseType,
        required = item.required,
        displayOrder = item.displayOrder,
        documentVersion = item.documentVersion
    )

    private fun requiredText(value: String?, message: String): String =
        value?.trim()?.takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException(message)

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))

    private fun now(): LocalDateTime = LocalDateTime.now(clock)

    data class PublicConsentItem(
        val id: Long,
        val category: ConsentCategory,
        val title: String,
        val content: String,
        val contentHash: String,
        val responseType: ConsentResponseType,
        val required: Boolean,
        val displayOrder: Int,
        val documentVersion: Int
    )

    data class PublicEventPreview(
        val id: Long,
        val eventCode: String,
        val title: String,
        val description: String?,
        val activityType: String?,
        val planningMode: EventPlanningMode,
        val applicationStartsAt: LocalDateTime?,
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime?,
        val locationName: String?,
        val locationAddress: String?,
        val capacity: Int,
        val capacityLimited: Boolean,
        val joinedCount: Long,
        val hostCrewName: String?,
        val coHostCrewName: String?,
        val visibilityType: VisibilityType,
        val joinPolicy: JoinPolicy,
        val status: EventStatus,
        val paymentRequired: Boolean,
        val participationFee: BigDecimal?,
        val paymentCurrency: String?,
        val paymentDeadlineAt: LocalDateTime?,
        val allowNonMemberApplications: Boolean,
        val registrationState: String,
        val consentItems: List<PublicConsentItem>,
        val consentRevision: String? = null
    )

    data class PhoneVerifiedResult(
        val proofToken: String,
        val expiresInSeconds: Long,
        val existingAccountDetected: Boolean
    )

    data class ConsentResponseInput(
        val consentItemId: Long,
        val agreed: Boolean? = null,
        val responseText: String? = null,
        val documentVersion: Int? = null,
        val contentHash: String? = null
    )

    data class ApplyCommand(
        val proofToken: String,
        val phoneNumber: String,
        val name: String,
        val schoolId: Long?,
        val schoolName: String,
        val crewName: String,
        val privacyAccepted: Boolean,
        val privacyVersion: Int,
        val consentResponses: List<ConsentResponseInput>,
        val consentRevision: String? = null,
        val admissionTicket: String? = null,
        val thirdPartyAccepted: Boolean = false
    )

    data class ConsentSummary(
        val consentItemId: Long,
        val title: String,
        val agreed: Boolean?,
        val responseText: String?,
        /** A private answer hidden from the roster; the original is only in the response sheet. */
        val masked: Boolean = false
    )

    data class ChatAccessView(
        val chatUrl: String?,
        val chatPasscode: String?,
        val chatInstructions: String?
    )

    data class PaymentInfoView(
        val participationFee: BigDecimal?,
        val paymentCurrency: String?,
        val bankName: String?,
        val bankAccountNumber: String?,
        val bankAccountHolder: String?,
        val paymentDeadlineAt: LocalDateTime?,
        val paymentInstructions: String?
    )

    data class NonMemberReceiptView(
        val receiptCode: String,
        val eventCode: String,
        val eventTitle: String,
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime?,
        val locationName: String?,
        val hostCrewName: String?,
        val coHostCrewName: String?,
        val name: String?,
        val schoolName: String,
        val crewName: String,
        val maskedPhone: String?,
        val status: ParticipantStatus,
        val paymentRequired: Boolean,
        val paymentStatus: PaymentStatus?,
        val paymentInfo: PaymentInfoView?,
        val chatAccess: ChatAccessView?,
        val consentAnswers: List<ConsentSummary>,
        val appliedAt: LocalDateTime,
        val canCancel: Boolean,
        val eventCancelled: Boolean,
        val alreadyConverted: Boolean,
        val conversionToken: String?
    )

    data class LookupVerifiedResult(
        val proofToken: String,
        val expiresInSeconds: Long,
        val receipt: NonMemberReceiptView
    )

    data class UnifiedRosterItem(
        val participantType: String,
        val participantKey: String,
        val participantId: Long,
        val userId: Long?,
        val receiptCode: String?,
        val name: String,
        val schoolName: String?,
        val crewName: String?,
        val studentNumber: String?,
        val maskedPhone: String?,
        val convertedFromNonMember: Boolean,
        val status: ParticipantStatus,
        val paymentStatus: PaymentStatus?,
        val managerMemo: String?,
        val joinedAt: LocalDateTime,
        val consentAnswers: List<ConsentSummary>,
        val canApprove: Boolean,
        val canRemove: Boolean
    )

    companion object {
        /**
         * What the applicant agreed to, stored on the application with its time (joined_at):
         * 1 = one checkbox for collection and use; 2 = collection and use, and provision to the event's
         * managers, agreed to separately. Version 1 stays accepted for screens that are already open.
         */
        const val SEPARATE_PROVISION_VERSION = 2
        val PRIVACY_VERSIONS = 1..SEPARATE_PROVISION_VERSION
        const val PROOF_TTL_SECONDS = 900L
        const val CONVERSION_TOKEN_TTL_SECONDS = 3600L
        private val BLOCKING_MEMBER_STATUSES = listOf(
            ParticipantStatus.JOINED,
            ParticipantStatus.PENDING,
            ParticipantStatus.CONSENT_PENDING,
            ParticipantStatus.REMOVED
        )
    }
}
