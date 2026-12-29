package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentDraftRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.math.BigDecimal
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.HexFormat
import java.util.regex.Pattern

@Service
class EventConsentService(
    private val clock: Clock,
    private val accountRepository: AccountRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val eventRepository: EventRepository,
    private val participantRepository: EventParticipantRepository,
    private val consentItemRepository: EventConsentItemRepository,
    private val participantConsentRepository: EventParticipantConsentRepository,
    private val participantConsentDraftRepository: EventParticipantConsentDraftRepository,
    private val managerActionLogRepository: ManagerActionLogRepository,
    private val organizerGroupService: OrganizerGroupService,
    private val collaboration: EventCrewCollaborationService,
    private val xlsxWriter: SimpleXlsxWriter,
    private val guests: EventGuestApplicationRepository,
    private val nonMemberParticipants: EventNonMemberParticipantRepository,
    private val nonMemberConsents: EventNonMemberConsentRepository
) {

    companion object {
        private const val MAX_CONSENT_WINDOW_MINUTES = 1440
        private const val MAX_RESPONSE_TEXT_LENGTH = 5000
        private val EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
        private val PHONE_PATTERN = Pattern.compile("^[0-9+() .-]+$")
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun configure(
        accountId: Long,
        eventId: Long,
        consentWindowMinutes: Int?,
        commands: List<ConsentItemCommand>?
    ): ConsentConfiguration {
        val account = getAccount(accountId)
        // Serialize configuration with admission so immutable evidence cannot race a new participant.
        val event = eventRepository.findByIdForUpdate(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
        requireEventManager(account, event)

        val safeCommands = commands ?: emptyList()
        val existingItems = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId)
        val locked = configurationLocked(eventId)
        val normalizedWindow = if (safeCommands.isEmpty()) null else consentWindowMinutes
        // A normal event edit resends unchanged configuration. Preserve item identity/hash/version;
        // never delete/recreate documents already used by participants (including cancelled ones).
        if (event.consentWindowMinutes == normalizedWindow && existingItems.size == safeCommands.size &&
            existingItems.zip(safeCommands.sortedBy { it.displayOrder }).all { (item, command) ->
                item.category == command.category && item.title == command.title.trim() &&
                    item.content == command.content.trim() && item.responseType == command.responseType &&
                    item.required == command.required && item.displayOrder == command.displayOrder
            }
        ) return ConsentConfiguration(event.consentWindowMinutes, existingItems, locked)
        if (locked) {
            throw IllegalStateException("Consent items cannot be changed after an event has participants")
        }

        if (safeCommands.isEmpty()) {
            consentItemRepository.deleteByEventId(eventId)
            consentItemRepository.flush()
            event.updateConsentWindowMinutes(null)
            eventRepository.save(event)
            return ConsentConfiguration(null, emptyList())
        }
        if (consentWindowMinutes == null ||
            consentWindowMinutes < 1 ||
            consentWindowMinutes > MAX_CONSENT_WINDOW_MINUTES
        ) {
            throw IllegalArgumentException("Consent window must be between 1 and 1440 minutes")
        }
        validateSensitiveInformationConfiguration(safeCommands)

        val displayOrders = mutableSetOf<Int>()
        for (command in safeCommands) {
            if (command.category == null) {
                throw IllegalArgumentException("Consent category is required")
            }
            if (command.responseType == null) {
                throw IllegalArgumentException("Consent response type is required")
            }
            if (command.responseType == ConsentResponseType.INFORMATION && command.required) {
                throw IllegalArgumentException("Information-only items cannot be required")
            }
            if (command.title.isBlank()) {
                throw IllegalArgumentException("Consent title is required")
            }
            if (command.content.isBlank()) {
                throw IllegalArgumentException("Consent content is required")
            }
            if (command.displayOrder < 0 || !displayOrders.add(command.displayOrder)) {
                throw IllegalArgumentException("Consent display orders must be unique non-negative values")
            }
        }

        consentItemRepository.deleteByEventId(eventId)
        consentItemRepository.flush()
        val savedItems = safeCommands.map { command ->
            val normalizedTitle = command.title.trim()
            val normalizedContent = command.content.trim()
            consentItemRepository.save(
                EventConsentItem(
                    event = event,
                    category = command.category!!,
                    title = normalizedTitle,
                    content = normalizedContent,
                    contentHash = sha256(normalizedContent),
                    responseType = command.responseType!!,
                    required = command.required,
                    displayOrder = command.displayOrder,
                    documentVersion = 1,
                    createdBy = account
                )
            )
        }.sortedBy { it.displayOrder }
        event.updateConsentWindowMinutes(consentWindowMinutes)
        eventRepository.save(event)
        return ConsentConfiguration(consentWindowMinutes, savedItems)
    }

    @Transactional(readOnly = true)
    fun getConfiguration(accountId: Long, eventId: Long, dashboard: Boolean): ConsentConfiguration {
        val account = getAccount(accountId)
        val event = getEvent(eventId)
        if (dashboard) {
            requireDashboardViewer(account, event)
        } else if (!participantRepository.existsByEventIdAndAccountIdAndStatusIn(
                eventId,
                accountId,
                listOf(
                    ParticipantStatus.CONSENT_PENDING,
                    ParticipantStatus.JOINED,
                    ParticipantStatus.PENDING,
                    ParticipantStatus.CANCELLED
                )
            )
        ) {
            throw ForbiddenException("Consent documents are available only after applying to the event")
        }
        return ConsentConfiguration(
            event.consentWindowMinutes,
            consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId),
            configurationLocked(eventId)
        )
    }

    private fun configurationLocked(eventId: Long): Boolean =
        participantRepository.existsByEventId(eventId) || guests.existsByEventId(eventId) ||
            nonMemberParticipants.existsByEventId(eventId) ||
            participantConsentRepository.existsByConsentItemEventId(eventId)

    @Transactional(readOnly = true)
    fun getParticipantState(accountId: Long, eventId: Long): ParticipantConsentState {
        getAccount(accountId)
        getEvent(eventId)
        val participant = participantRepository.findByEventIdAndAccountId(eventId, accountId)
            .orElseThrow { ResourceNotFoundException("Participant not found") }
        val items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId)
        val responses = participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.id!!)
        val drafts = if (participant.status == ParticipantStatus.CONSENT_PENDING) {
            participantConsentDraftRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.id!!)
        } else {
            emptyList()
        }
        return ParticipantConsentState(participant, items, responses, drafts)
    }

    @Transactional(noRollbackFor = [ConsentDeadlineExpiredException::class])
    fun saveDraft(
        accountId: Long,
        eventId: Long,
        commands: List<ConsentResponseCommand>?
    ): ParticipantConsentState {
        getAccount(accountId)
        getEvent(eventId)
        val participant = participantRepository.findByEventIdAndAccountIdForUpdate(eventId, accountId)
            .orElseThrow { ResourceNotFoundException("Participant not found") }
        if (participant.status != ParticipantStatus.CONSENT_PENDING) {
            throw IllegalStateException("Participant is not awaiting consent")
        }

        val now = LocalDateTime.now(clock)
        if (participant.consentDueAt == null || !now.isBefore(participant.consentDueAt)) {
            participant.cancelForConsentDeadline(now)
            participantConsentDraftRepository.deleteByParticipantId(participant.id!!)
            participantRepository.save(participant)
            throw ConsentDeadlineExpiredException(
                "Consent deadline has expired and the application was cancelled"
            )
        }

        val items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId)
        val itemsById = items.associateBy { it.id }
        val safeCommands = commands ?: emptyList()
        val seenItemIds = mutableSetOf<Long>()
        val drafts = mutableListOf<EventParticipantConsentDraft>()
        // The page autosaves while the member types, so a health answer can arrive before the separate
        // consent is ticked. It is not stored until the same draft carries that consent.
        val sensitiveConsentGiven = safeCommands.any { command ->
            command.agreed == true && itemsById[command.consentItemId]?.let(ConsentAnswerPrivacy::isSensitiveConsent) == true
        }
        for (command in safeCommands) {
            val item = if (command.consentItemId == null) null else itemsById[command.consentItemId]
            if (item == null || !seenItemIds.add(item.id!!)) {
                throw IllegalArgumentException("Draft responses must reference unique event consent items")
            }
            validateCurrentDocument(item, command)
            validateDraftResponse(item, command)
            val withheld = !sensitiveConsentGiven && ConsentAnswerPrivacy.needsSensitiveConsent(item)
            if (!withheld && !isEmptyDraft(item, command)) {
                drafts.add(
                    EventParticipantConsentDraft(
                        participant = participant,
                        consentItem = item,
                        agreed = if (item.responseType == ConsentResponseType.CHECKBOX) command.agreed else null,
                        responseText = normalizeResponseText(command.responseText),
                        documentVersion = item.documentVersion,
                        contentHash = item.contentHash
                    )
                )
            }
        }

        participantConsentDraftRepository.deleteByParticipantId(participant.id!!)
        participantConsentDraftRepository.flush()
        participantConsentDraftRepository.saveAll(drafts)
        return ParticipantConsentState(participant, items, emptyList(), drafts)
    }

    fun prepareForConsent(
        event: Event,
        participant: EventParticipant,
        targetStatus: ParticipantStatus
    ): Boolean {
        if (!hasConsentItems(event.id!!) || participant.consentCompletedAt != null) {
            return false
        }
        if (event.consentWindowMinutes == null) {
            throw IllegalStateException("Event consent window is not configured")
        }
        participant.beginConsent(
            targetStatus,
            LocalDateTime.now(clock).plusMinutes(event.consentWindowMinutes!!.toLong())
        )
        return true
    }

    @Transactional(readOnly = true)
    fun hasConsentItems(eventId: Long): Boolean {
        return consentItemRepository.countByEventId(eventId) > 0
    }

    @Transactional(noRollbackFor = [ConsentDeadlineExpiredException::class], isolation = Isolation.READ_COMMITTED)
    fun submitResponses(
        accountId: Long,
        eventId: Long,
        commands: List<ConsentResponseCommand>?,
        ipAddress: String?,
        userAgent: String?
    ): ParticipantConsentState {
        getAccount(accountId)
        getEvent(eventId)
        val participant = participantRepository.findByEventIdAndAccountIdForUpdate(eventId, accountId)
            .orElseThrow { ResourceNotFoundException("Participant not found") }

        if (participant.status != ParticipantStatus.CONSENT_PENDING) {
            if (participant.consentCompletedAt != null) {
                return getParticipantState(accountId, eventId)
            }
            throw IllegalStateException("Participant is not awaiting consent")
        }

        val now = LocalDateTime.now(clock)
        if (participant.consentDueAt == null || !now.isBefore(participant.consentDueAt)) {
            participant.cancelForConsentDeadline(now)
            participantConsentDraftRepository.deleteByParticipantId(participant.id!!)
            participantRepository.save(participant)
            throw ConsentDeadlineExpiredException(
                "Consent deadline has expired and the application was cancelled"
            )
        }

        val items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId)
        val responsesByItem = mutableMapOf<Long, ConsentResponseCommand>()
        for (command in (commands ?: emptyList())) {
            if (command.consentItemId == null || responsesByItem.put(command.consentItemId, command) != null) {
                throw IllegalArgumentException("Each consent item must have exactly one response")
            }
        }
        val expectedIds = items.mapNotNull { it.id }.toSet()
        if (responsesByItem.keys != expectedIds) {
            throw IllegalArgumentException("A response is required for every consent item")
        }
        for (item in items) {
            val response = responsesByItem[item.id]!!
            validateCurrentDocument(item, response)
            validateResponse(item, response)
        }
        val sensitiveConsentGiven = validateSensitiveInformationConsent(items, responsesByItem)

        val safeIpAddress = truncate(ipAddress, 45)
        val safeUserAgent = truncate(userAgent, 500)
        for (item in items) {
            val response = responsesByItem[item.id]!!
            // Every item is answered, so an untouched health checkbox arrives as false. Without the
            // sensitive-information consent nothing about the participant's health may be kept.
            val withheld = !sensitiveConsentGiven && ConsentAnswerPrivacy.needsSensitiveConsent(item)
            participantConsentRepository.save(
                EventParticipantConsent(
                    participant = participant,
                    consentItem = item,
                    agreed = if (withheld) null else response.agreed,
                    responseText = normalizeResponseText(response.responseText),
                    documentVersion = item.documentVersion,
                    titleSnapshot = item.title,
                    contentSnapshot = item.content,
                    contentHash = item.contentHash,
                    respondedAt = now,
                    ipAddress = safeIpAddress,
                    userAgent = safeUserAgent
                )
            )
        }
        participant.completeConsent(now)
        participantConsentDraftRepository.deleteByParticipantId(participant.id!!)
        if (participant.status == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(participant.event.isPaymentRequired())
        }
        participantRepository.save(participant)
        return ParticipantConsentState(
            participant,
            items,
            participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.id!!),
            emptyList()
        )
    }

    @Transactional
    fun cancelExpiredConsentApplications() {
        val now = LocalDateTime.now(clock)
        val expired = participantRepository.findExpiredForUpdate(
            ParticipantStatus.CONSENT_PENDING,
            now
        )
        expired.forEach { participant ->
            participant.cancelForConsentDeadline(now)
            participantConsentDraftRepository.deleteByParticipantId(participant.id!!)
        }
        participantRepository.saveAll(expired)
    }

    @Transactional
    fun discardDrafts(participantId: Long?) {
        if (participantId != null) {
            participantConsentDraftRepository.deleteByParticipantId(participantId)
        }
    }

    @Transactional(readOnly = true)
    fun getManagerResponseSheet(accountId: Long, eventId: Long): ManagerResponseSheet {
        val account = getAccount(accountId)
        val event = getEvent(eventId)
        requireEventManager(account, event)
        return buildManagerResponseSheet(account, event, false)
    }

    @Transactional
    fun revealManagerResponseSheet(accountId: Long, eventId: Long, reason: String?): ManagerResponseSheet {
        val account = getAccount(accountId)
        val event = getEvent(eventId)
        requireSensitiveDataManager(account, event)
        val safeReason = validateAuditReason(reason)
        recordManagerAction(account, event, "VIEW_SENSITIVE_CONSENT_RESPONSES", safeReason)
        return buildManagerResponseSheet(account, event, true)
    }

    @Transactional
    fun exportManagerResponseSheet(
        accountId: Long,
        eventId: Long,
        reason: String?,
        includeSensitive: Boolean,
        selectedItemIds: Collection<Long>?
    ): ConsentExport {
        val account = getAccount(accountId)
        val event = getEvent(eventId)
        requireSensitiveDataManager(account, event)
        val safeReason = validateAuditReason(reason)
        val sheet = buildManagerResponseSheet(account, event, true)
        val availableItemIds = sheet.items.map { it.id }.toSet()
        val requestedItemIds = if (selectedItemIds.isNullOrEmpty()) {
            availableItemIds.toMutableSet()
        } else {
            selectedItemIds.toMutableSet()
        }
        if (!availableItemIds.containsAll(requestedItemIds)) {
            throw IllegalArgumentException("Export fields must belong to the event response sheet")
        }
        val exportsSensitiveAnswers = includeSensitive && sheet.items.any { item ->
            requestedItemIds.contains(item.id) &&
                item.privacyLevel == PrivacyLevel.SENSITIVE &&
                // A ticked health box is an answer; only the consent itself is not.
                (item.category != ConsentCategory.SENSITIVE_INFORMATION || item.responseType != ConsentResponseType.CHECKBOX)
        }
        if (exportsSensitiveAnswers) {
            sheet.items
                .filter { it.category == ConsentCategory.SENSITIVE_INFORMATION }
                .filter { it.responseType == ConsentResponseType.CHECKBOX }
                .map { it.id }
                .forEach { requestedItemIds.add(it) }
        }
        val exportedItems = sheet.items
            .filter { requestedItemIds.contains(it.id) }
            .filter { it.responseType != ConsentResponseType.INFORMATION }
            .filter { includeSensitive || it.privacyLevel != PrivacyLevel.SENSITIVE }

        val responseRows = mutableListOf<List<String>>()
        val headers = mutableListOf("참가자", "상태", "제출 상태", "제출 일시")
        exportedItems.forEach { headers.add(it.title) }
        responseRows.add(headers)
        for (participant in sheet.participants) {
            val answersByItem = participant.answers.associateBy { it.consentItemId }
            val row = mutableListOf(
                participant.displayName,
                participantStatusLabel(participant.status),
                if (participant.consentCompletedAt == null) "미제출" else "제출 완료",
                formatDateTime(participant.consentCompletedAt)
            )
            for (item in exportedItems) {
                row.add(exportAnswer(item, answersByItem[item.id]))
            }
            responseRows.add(row)
        }

        val noticeRows = listOf(
            listOf("개인정보 보호 안내", "이 파일은 행사 운영 목적으로만 사용하고 이용 목적이 끝나면 안전하게 삭제해 주세요."),
            listOf("행사", event.title),
            listOf("내보낸 시각", formatDateTime(LocalDateTime.now(clock))),
            listOf("내보낸 사람 계정", account.id.toString()),
            listOf("사유", safeReason),
            listOf("민감정보 포함", if (includeSensitive) "포함" else "제외"),
            listOf("주의", "다운로드된 파일은 BoardBuddy에서 회수하거나 접근을 취소할 수 없습니다.")
        )
        val workbook = xlsxWriter.write(
            listOf(
                SimpleXlsxWriter.SheetData("응답 시트", responseRows),
                SimpleXlsxWriter.SheetData("개인정보 안내", noticeRows)
            )
        )
        recordManagerAction(
            account,
            event,
            "EXPORT_CONSENT_RESPONSES",
            truncate("$safeReason | fields=${exportedItems.size} | sensitive=$includeSensitive", 500)!!
        )
        val filename = "event-${event.id}-responses-${LocalDateTime.now(clock).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))}.xlsx"
        return ConsentExport(filename, workbook)
    }

    private fun buildManagerResponseSheet(account: Account, event: Event, revealPrivateValues: Boolean): ManagerResponseSheet {
        val items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(event.id!!)
        val participants = participantRepository.findByEventId(event.id!!).sortedWith(
            compareBy(nullsLast(naturalOrder())) { it.joinedAt }
        )
        val accountIds = participants.mapNotNull { it.account.id }.toSet()
        val profilesByAccountId = accountProfileRepository.findByAccountIdIn(accountIds).associateBy { it.accountId }
        val responsesByParticipantId = participantConsentRepository
            .findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(event.id!!)
            .groupBy { it.participant.id!! }

        val responseItems = items.map { item ->
            ManagerResponseItem(
                id = item.id!!,
                title = item.title,
                category = item.category,
                responseType = item.responseType,
                required = item.required,
                displayOrder = item.displayOrder,
                privacyLevel = ConsentAnswerPrivacy.level(item)
            )
        }
        val responseParticipants = participants.map { participant ->
            val profile = profilesByAccountId[participant.account.id]
            val answers = responsesByParticipantId.getOrDefault(participant.id!!, emptyList())
                .map { response ->
                    managerAnswer(
                        response.consentItem,
                        response.agreed,
                        response.responseText,
                        response.respondedAt,
                        revealPrivateValues
                    )
                }
            ManagerResponseParticipant(
                participantId = participant.id!!,
                accountId = participant.account.id!!,
                displayName = profile?.displayName ?: "이름 없음",
                status = participant.status,
                consentCompletedAt = participant.consentCompletedAt,
                answers = answers,
                participantKey = "M-${participant.id}"
            )
        }
        // Converted non-members are already listed as members with their copied answers.
        val nonMembers = nonMemberParticipants.findByEventIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(event.id!!)
        val nonMemberAnswers = if (nonMembers.isEmpty()) emptyMap() else {
            nonMemberConsents.findByParticipantIdIn(nonMembers.mapNotNull { it.id }).groupBy { it.participant.id!! }
        }
        val nonMemberRows = nonMembers.map { nonMember ->
            ManagerResponseParticipant(
                participantId = nonMember.id!!,
                accountId = null,
                displayName = "${nonMember.nonMember.name ?: "보관 기간 종료"} (비회원)",
                status = nonMember.status,
                consentCompletedAt = nonMember.joinedAt,
                answers = nonMemberAnswers[nonMember.id].orEmpty().map { response ->
                    managerAnswer(
                        response.consentItem,
                        response.agreed,
                        response.responseText,
                        response.respondedAt,
                        revealPrivateValues
                    )
                },
                participantKey = "NM-${nonMember.publicCode}"
            )
        }
        val canManageSensitive = canManageSensitiveData(account, event)
        return ManagerResponseSheet(
            eventId = event.id!!,
            eventTitle = event.title,
            items = responseItems,
            participants = responseParticipants + nonMemberRows,
            canRevealSensitive = canManageSensitive,
            canExport = canManageSensitive,
            privateValuesRevealed = revealPrivateValues
        )
    }

    private fun managerAnswer(
        item: EventConsentItem,
        agreed: Boolean?,
        originalText: String?,
        respondedAt: LocalDateTime?,
        revealPrivateValues: Boolean
    ): ManagerResponseAnswer {
        val masked = !revealPrivateValues && ConsentAnswerPrivacy.isPrivateAnswer(item, agreed, originalText)
        val responseText = if (masked) {
            originalText?.let { ConsentAnswerPrivacy.mask(item.responseType, ConsentAnswerPrivacy.level(item), it) }
        } else {
            originalText
        }
        return ManagerResponseAnswer(
            consentItemId = item.id!!,
            agreed = if (masked) null else agreed,
            responseText = responseText,
            masked = masked,
            respondedAt = respondedAt
        )
    }

    private fun exportAnswer(item: ManagerResponseItem, answer: ManagerResponseAnswer?): String {
        if (answer == null) {
            return "-"
        }
        if (item.responseType == ConsentResponseType.CHECKBOX) {
            // Null once a health answer has passed its retention period; that is not a refusal.
            return when (answer.agreed) {
                true -> "동의"
                false -> "미동의"
                null -> "-"
            }
        }
        return answer.responseText ?: "-"
    }

    private fun participantStatusLabel(status: ParticipantStatus): String {
        return when (status) {
            ParticipantStatus.JOINED -> "참가 확정"
            ParticipantStatus.PENDING -> "승인 대기"
            ParticipantStatus.CONSENT_PENDING -> "응답 대기"
            ParticipantStatus.CANCELLED -> "취소"
            ParticipantStatus.REMOVED -> "제외"
        }
    }

    private fun formatDateTime(value: LocalDateTime?): String {
        return value?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) ?: "-"
    }

    private fun validateAuditReason(reason: String?): String {
        val safeReason = reason?.trim() ?: ""
        if (safeReason.length < 5 || safeReason.length > 300) {
            throw IllegalArgumentException("A privacy access reason between 5 and 300 characters is required")
        }
        return safeReason
    }

    private fun recordManagerAction(account: Account, event: Event, actionType: String, reason: String) {
        managerActionLogRepository.save(
            ManagerActionLog(
                managerAccount = account,
                event = event,
                actionType = actionType,
                reason = reason
            )
        )
    }

    private fun canManageSensitiveData(account: Account, event: Event): Boolean {
        return account.isPlatformAdmin ||
            event.createdByUserId == account.id ||
            (event.legacyOrganizerGroup?.id?.let { organizerGroupService.canManageSensitiveResponses(account, it) }
                ?: collaboration.managesEvent(account, event))
    }

    private fun requireSensitiveDataManager(account: Account, event: Event) {
        requireEventManager(account, event)
        if (!canManageSensitiveData(account, event)) {
            throw ForbiddenException("You do not have permission to reveal or export private responses")
        }
    }

    private fun getAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
    }

    private fun getEvent(eventId: Long): Event {
        return eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
    }

    private fun requireEventManager(account: Account, event: Event) {
        if (!account.isPlatformAdmin &&
            !(event.legacyOrganizerGroup?.id?.let { organizerGroupService.canManageParties(account, it) }
                ?: collaboration.managesEvent(account, event))
        ) {
            throw ForbiddenException("You do not have permission to configure event consents")
        }
    }

    private fun requireDashboardViewer(account: Account, event: Event) {
        if (!account.isPlatformAdmin &&
            !(event.legacyOrganizerGroup?.id?.let { organizerGroupService.isMember(account, it) }
                ?: collaboration.managesEvent(account, event))
        ) {
            throw ForbiddenException("You do not have permission to view event consents")
        }
    }

    private fun sha256(content: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(content.toByteArray(StandardCharsets.UTF_8))
            HexFormat.of().formatHex(digest)
        } catch (exception: NoSuchAlgorithmException) {
            throw IllegalStateException("SHA-256 is not available", exception)
        }
    }

    private fun truncate(value: String?, maxLength: Int): String? {
        if (value.isNullOrBlank()) {
            return null
        }
        val trimmed = value.trim()
        return if (trimmed.length <= maxLength) trimmed else trimmed.substring(0, maxLength)
    }

    private fun validateCurrentDocument(item: EventConsentItem, response: ConsentResponseCommand) {
        if (response.documentVersion != item.documentVersion ||
            item.contentHash != response.contentHash
        ) {
            throw IllegalStateException("Consent document changed; reload the current version")
        }
    }

    private fun validateSensitiveInformationConfiguration(commands: List<ConsentItemCommand>) {
        val collectsSensitiveInformation = commands.any { command ->
            command.category == ConsentCategory.MEDICATION_INFORMATION ||
                command.category == ConsentCategory.DIETARY_ACCESSIBILITY
        }
        val hasSeparateSensitiveConsent = commands.any { command ->
            command.category == ConsentCategory.SENSITIVE_INFORMATION &&
                command.responseType == ConsentResponseType.CHECKBOX
        }
        if (collectsSensitiveInformation && !hasSeparateSensitiveConsent) {
            throw IllegalArgumentException(
                "Medication, health, dietary, or accessibility fields require a separate sensitive-information checkbox"
            )
        }
    }

    /** Refuses a health answer, typed or ticked, without the separate consent. Returns whether it was given. */
    private fun validateSensitiveInformationConsent(
        items: List<EventConsentItem>,
        responsesByItem: Map<Long, ConsentResponseCommand>
    ): Boolean {
        val consented = items.any { item ->
            ConsentAnswerPrivacy.isSensitiveConsent(item) && responsesByItem[item.id]?.agreed == true
        }
        val answered = items.any { item ->
            val response = responsesByItem[item.id]
            ConsentAnswerPrivacy.needsSensitiveConsent(item) && response != null &&
                (response.agreed == true || normalizeResponseText(response.responseText) != null)
        }
        if (answered && !consented) {
            throw IllegalArgumentException(
                "Sensitive-information consent is required when health or accessibility information is provided"
            )
        }
        return consented
    }

    private fun validateDraftResponse(item: EventConsentItem, response: ConsentResponseCommand) {
        val responseText = normalizeResponseText(response.responseText)
        if (responseText != null && responseText.length > MAX_RESPONSE_TEXT_LENGTH) {
            throw IllegalArgumentException("Text responses must be 5000 characters or fewer")
        }
        when (item.responseType) {
            ConsentResponseType.CHECKBOX -> {
                if (responseText != null) {
                    throw IllegalArgumentException("Checkbox draft items accept a boolean only")
                }
            }
            ConsentResponseType.TEXT,
            ConsentResponseType.TEXTAREA,
            ConsentResponseType.EMAIL,
            ConsentResponseType.PHONE,
            ConsentResponseType.NUMBER,
            ConsentResponseType.DATE,
            ConsentResponseType.TIME,
            ConsentResponseType.URL -> {
                if (response.agreed != null) {
                    throw IllegalArgumentException("Text draft items accept text only")
                }
            }
            ConsentResponseType.INFORMATION -> {
                if (response.agreed != null || responseText != null) {
                    throw IllegalArgumentException("Information items do not accept a draft answer")
                }
            }
        }
    }

    private fun isEmptyDraft(item: EventConsentItem, response: ConsentResponseCommand): Boolean {
        return when (item.responseType) {
            ConsentResponseType.CHECKBOX -> response.agreed == null
            ConsentResponseType.INFORMATION -> true
            else -> normalizeResponseText(response.responseText) == null
        }
    }

    private fun validateResponse(item: EventConsentItem, response: ConsentResponseCommand) {
        val responseText = normalizeResponseText(response.responseText)
        if (responseText != null && responseText.length > MAX_RESPONSE_TEXT_LENGTH) {
            throw IllegalArgumentException("Text responses must be 5000 characters or fewer")
        }

        when (item.responseType) {
            ConsentResponseType.CHECKBOX -> {
                if (response.agreed == null || responseText != null) {
                    throw IllegalArgumentException("Checkbox items require one boolean answer")
                }
                if (item.required && !response.agreed) {
                    throw IllegalArgumentException("Required consent items must be accepted")
                }
            }
            ConsentResponseType.TEXT,
            ConsentResponseType.TEXTAREA,
            ConsentResponseType.EMAIL,
            ConsentResponseType.PHONE,
            ConsentResponseType.NUMBER,
            ConsentResponseType.DATE,
            ConsentResponseType.TIME,
            ConsentResponseType.URL -> {
                if (response.agreed != null) {
                    throw IllegalArgumentException("Text items accept text only")
                }
                if (item.required && responseText == null) {
                    throw IllegalArgumentException("Required text items must be completed")
                }
                validateResponseTextFormat(item.responseType, responseText)
            }
            ConsentResponseType.INFORMATION -> {
                if (response.agreed != null || responseText != null) {
                    throw IllegalArgumentException("Information items do not accept an answer")
                }
            }
        }
    }

    private fun validateResponseTextFormat(responseType: ConsentResponseType, value: String?) {
        if (value == null) {
            return
        }
        when (responseType) {
            ConsentResponseType.EMAIL -> {
                if (value.length > 254 || !EMAIL_PATTERN.matcher(value).matches()) {
                    throw IllegalArgumentException("A valid email address is required")
                }
            }
            ConsentResponseType.PHONE -> {
                val digitCount = value.chars().filter { Character.isDigit(it) }.count()
                if (value.length > 50 || digitCount < 7 || digitCount > 15 ||
                    !PHONE_PATTERN.matcher(value).matches()
                ) {
                    throw IllegalArgumentException("A valid phone number is required")
                }
            }
            ConsentResponseType.NUMBER -> {
                try {
                    BigDecimal(value)
                } catch (exception: NumberFormatException) {
                    throw IllegalArgumentException("A valid number is required")
                }
            }
            ConsentResponseType.DATE -> parseDate(value)
            ConsentResponseType.TIME -> parseTime(value)
            ConsentResponseType.URL -> validateUrl(value)
            else -> {
                // General text response types need no additional format validation.
            }
        }
    }

    private fun parseDate(value: String) {
        try {
            LocalDate.parse(value)
        } catch (exception: DateTimeParseException) {
            throw IllegalArgumentException("A valid ISO date is required")
        }
    }

    private fun parseTime(value: String) {
        try {
            LocalTime.parse(value)
        } catch (exception: DateTimeParseException) {
            throw IllegalArgumentException("A valid ISO time is required")
        }
    }

    private fun validateUrl(value: String) {
        try {
            val uri = URI(value)
            if (value.length > 2000 ||
                uri.host == null ||
                !("http".equals(uri.scheme, ignoreCase = true) || "https".equals(uri.scheme, ignoreCase = true))
            ) {
                throw IllegalArgumentException("A valid HTTP or HTTPS URL is required")
            }
        } catch (exception: URISyntaxException) {
            throw IllegalArgumentException("A valid HTTP or HTTPS URL is required")
        }
    }

    private fun normalizeResponseText(value: String?): String? {
        if (value.isNullOrBlank()) {
            return null
        }
        return value.trim()
    }

    data class ConsentItemCommand(
        val category: ConsentCategory?,
        val title: String,
        val content: String,
        val responseType: ConsentResponseType?,
        val required: Boolean,
        val displayOrder: Int
    )

    data class ConsentResponseCommand(
        val consentItemId: Long?,
        val documentVersion: Int,
        val contentHash: String,
        val agreed: Boolean?,
        val responseText: String?
    )

    data class ConsentConfiguration(
        val consentWindowMinutes: Int?,
        val items: List<EventConsentItem>,
        val configurationLocked: Boolean = false
    )

    data class ParticipantConsentState(
        val participant: EventParticipant,
        val items: List<EventConsentItem>,
        val responses: List<EventParticipantConsent>,
        val drafts: List<EventParticipantConsentDraft>
    )

    enum class PrivacyLevel {
        GENERAL,
        PERSONAL,
        SENSITIVE
    }

    data class ManagerResponseItem(
        val id: Long,
        val title: String,
        val category: ConsentCategory,
        val responseType: ConsentResponseType,
        val required: Boolean,
        val displayOrder: Int,
        val privacyLevel: PrivacyLevel
    )

    data class ManagerResponseAnswer(
        val consentItemId: Long,
        val agreed: Boolean?,
        val responseText: String?,
        val masked: Boolean,
        val respondedAt: LocalDateTime?
    )

    data class ManagerResponseParticipant(
        val participantId: Long,
        /** Null for a non-member; [participantId] is unique only within members or non-members. */
        val accountId: Long?,
        val displayName: String,
        val status: ParticipantStatus,
        val consentCompletedAt: LocalDateTime?,
        val answers: List<ManagerResponseAnswer>,
        val participantKey: String
    )

    data class ManagerResponseSheet(
        val eventId: Long,
        val eventTitle: String,
        val items: List<ManagerResponseItem>,
        val participants: List<ManagerResponseParticipant>,
        val canRevealSensitive: Boolean,
        val canExport: Boolean,
        val privateValuesRevealed: Boolean
    )

    data class ConsentExport(val filename: String, val content: ByteArray)
}
