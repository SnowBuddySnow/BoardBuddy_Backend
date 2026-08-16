package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft;
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentDraftRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class EventConsentService {

    private static final int MAX_CONSENT_WINDOW_MINUTES = 1_440;
    private static final int MAX_RESPONSE_TEXT_LENGTH = 5_000;
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[0-9+() .-]+$");

    private final Clock clock;
    private final AccountRepository accountRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final EventRepository eventRepository;
    private final EventParticipantRepository participantRepository;
    private final EventConsentItemRepository consentItemRepository;
    private final EventParticipantConsentRepository participantConsentRepository;
    private final EventParticipantConsentDraftRepository participantConsentDraftRepository;
    private final ManagerActionLogRepository managerActionLogRepository;
    private final OrganizerGroupService organizerGroupService;
    private final SimpleXlsxWriter xlsxWriter;

    @Transactional
    public ConsentConfiguration configure(
            Long accountId,
            Long eventId,
            Integer consentWindowMinutes,
            List<ConsentItemCommand> commands
    ) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        requireEventManager(account, event);

        if (participantRepository.existsByEventId(eventId)
                || participantConsentRepository.existsByConsentItemEventId(eventId)) {
            throw new IllegalStateException("Consent items cannot be changed after an event has participants");
        }

        List<ConsentItemCommand> safeCommands = commands == null ? List.of() : commands;
        if (safeCommands.isEmpty()) {
            consentItemRepository.deleteByEventId(eventId);
            consentItemRepository.flush();
            event.updateConsentWindowMinutes(null);
            eventRepository.save(event);
            return new ConsentConfiguration(null, List.of());
        }
        if (consentWindowMinutes == null
                || consentWindowMinutes < 1
                || consentWindowMinutes > MAX_CONSENT_WINDOW_MINUTES) {
            throw new IllegalArgumentException("Consent window must be between 1 and 1440 minutes");
        }
        validateSensitiveInformationConfiguration(safeCommands);

        Set<Integer> displayOrders = new HashSet<>();
        for (ConsentItemCommand command : safeCommands) {
            if (command.category() == null) {
                throw new IllegalArgumentException("Consent category is required");
            }
            if (command.responseType() == null) {
                throw new IllegalArgumentException("Consent response type is required");
            }
            if (command.responseType() == ConsentResponseType.INFORMATION && command.required()) {
                throw new IllegalArgumentException("Information-only items cannot be required");
            }
            if (command.title() == null || command.title().isBlank()) {
                throw new IllegalArgumentException("Consent title is required");
            }
            if (command.content() == null || command.content().isBlank()) {
                throw new IllegalArgumentException("Consent content is required");
            }
            if (command.displayOrder() < 0 || !displayOrders.add(command.displayOrder())) {
                throw new IllegalArgumentException("Consent display orders must be unique non-negative values");
            }
        }

        consentItemRepository.deleteByEventId(eventId);
        consentItemRepository.flush();
        List<EventConsentItem> savedItems = safeCommands.stream()
                .map(command -> {
                    String normalizedTitle = command.title().trim();
                    String normalizedContent = command.content().trim();
                    return consentItemRepository.save(EventConsentItem.builder()
                            .event(event)
                            .category(command.category())
                            .title(normalizedTitle)
                            .content(normalizedContent)
                            .contentHash(sha256(normalizedContent))
                            .responseType(command.responseType())
                            .required(command.required())
                            .displayOrder(command.displayOrder())
                            .documentVersion(1)
                            .createdBy(account)
                            .build());
                })
                .sorted((left, right) -> Integer.compare(left.getDisplayOrder(), right.getDisplayOrder()))
                .toList();
        event.updateConsentWindowMinutes(consentWindowMinutes);
        eventRepository.save(event);
        return new ConsentConfiguration(consentWindowMinutes, savedItems);
    }

    @Transactional(readOnly = true)
    public ConsentConfiguration getConfiguration(Long accountId, Long eventId, boolean dashboard) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        if (dashboard) {
            requireDashboardViewer(account, event);
        } else if (!participantRepository.existsByEventIdAndAccountIdAndStatusIn(
                eventId,
                accountId,
                List.of(
                        ParticipantStatus.CONSENT_PENDING,
                        ParticipantStatus.JOINED,
                        ParticipantStatus.PENDING,
                        ParticipantStatus.CANCELLED
                )
        )) {
            throw new ForbiddenException("Consent documents are available only after applying to the event");
        }
        return new ConsentConfiguration(
                event.getConsentWindowMinutes(),
                consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId)
        );
    }

    @Transactional(readOnly = true)
    public ParticipantConsentState getParticipantState(Long accountId, Long eventId) {
        getAccount(accountId);
        getEvent(eventId);
        EventParticipant participant = participantRepository.findByEventIdAndAccountId(eventId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));
        List<EventConsentItem> items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId);
        List<EventParticipantConsent> responses =
                participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.getId());
        List<EventParticipantConsentDraft> drafts = participant.getStatus() == ParticipantStatus.CONSENT_PENDING
                ? participantConsentDraftRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.getId())
                : List.of();
        return new ParticipantConsentState(participant, items, responses, drafts);
    }

    @Transactional(noRollbackFor = ConsentDeadlineExpiredException.class)
    public ParticipantConsentState saveDraft(
            Long accountId,
            Long eventId,
            List<ConsentResponseCommand> commands
    ) {
        getAccount(accountId);
        getEvent(eventId);
        EventParticipant participant = participantRepository.findByEventIdAndAccountIdForUpdate(eventId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));
        if (participant.getStatus() != ParticipantStatus.CONSENT_PENDING) {
            throw new IllegalStateException("Participant is not awaiting consent");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (participant.getConsentDueAt() == null || !now.isBefore(participant.getConsentDueAt())) {
            participant.cancelForConsentDeadline(now);
            participantConsentDraftRepository.deleteByParticipantId(participant.getId());
            participantRepository.save(participant);
            throw new ConsentDeadlineExpiredException(
                    "Consent deadline has expired and the application was cancelled"
            );
        }

        List<EventConsentItem> items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId);
        Map<Long, EventConsentItem> itemsById = items.stream()
                .collect(Collectors.toMap(EventConsentItem::getId, Function.identity()));
        List<ConsentResponseCommand> safeCommands = commands == null ? List.of() : commands;
        Set<Long> seenItemIds = new HashSet<>();
        List<EventParticipantConsentDraft> drafts = new ArrayList<>();
        for (ConsentResponseCommand command : safeCommands) {
            EventConsentItem item = command.consentItemId() == null ? null : itemsById.get(command.consentItemId());
            if (item == null || !seenItemIds.add(item.getId())) {
                throw new IllegalArgumentException("Draft responses must reference unique event consent items");
            }
            validateCurrentDocument(item, command);
            validateDraftResponse(item, command);
            if (!isEmptyDraft(item, command)) {
                drafts.add(EventParticipantConsentDraft.builder()
                        .participant(participant)
                        .consentItem(item)
                        .agreed(item.getResponseType() == ConsentResponseType.CHECKBOX ? command.agreed() : null)
                        .responseText(normalizeResponseText(command.responseText()))
                        .documentVersion(item.getDocumentVersion())
                        .contentHash(item.getContentHash())
                        .build());
            }
        }

        participantConsentDraftRepository.deleteByParticipantId(participant.getId());
        participantConsentDraftRepository.flush();
        participantConsentDraftRepository.saveAll(drafts);
        return new ParticipantConsentState(participant, items, List.of(), drafts);
    }

    public boolean prepareForConsent(
            Event event,
            EventParticipant participant,
            ParticipantStatus targetStatus
    ) {
        if (!hasConsentItems(event.getId()) || participant.getConsentCompletedAt() != null) {
            return false;
        }
        if (event.getConsentWindowMinutes() == null) {
            throw new IllegalStateException("Event consent window is not configured");
        }
        participant.beginConsent(
                targetStatus,
                LocalDateTime.now(clock).plusMinutes(event.getConsentWindowMinutes())
        );
        return true;
    }

    @Transactional(readOnly = true)
    public boolean hasConsentItems(Long eventId) {
        return consentItemRepository.countByEventId(eventId) > 0;
    }

    @Transactional(noRollbackFor = ConsentDeadlineExpiredException.class)
    public ParticipantConsentState submitResponses(
            Long accountId,
            Long eventId,
            List<ConsentResponseCommand> commands,
            String ipAddress,
            String userAgent
    ) {
        getAccount(accountId);
        getEvent(eventId);
        EventParticipant participant = participantRepository.findByEventIdAndAccountIdForUpdate(eventId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));

        if (participant.getStatus() != ParticipantStatus.CONSENT_PENDING) {
            if (participant.getConsentCompletedAt() != null) {
                return getParticipantState(accountId, eventId);
            }
            throw new IllegalStateException("Participant is not awaiting consent");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (participant.getConsentDueAt() == null || !now.isBefore(participant.getConsentDueAt())) {
            participant.cancelForConsentDeadline(now);
            participantConsentDraftRepository.deleteByParticipantId(participant.getId());
            participantRepository.save(participant);
            throw new ConsentDeadlineExpiredException(
                    "Consent deadline has expired and the application was cancelled"
            );
        }

        List<EventConsentItem> items = consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(eventId);
        Map<Long, ConsentResponseCommand> responsesByItem = new HashMap<>();
        for (ConsentResponseCommand command : commands == null ? List.<ConsentResponseCommand>of() : commands) {
            if (command.consentItemId() == null
                    || responsesByItem.put(command.consentItemId(), command) != null) {
                throw new IllegalArgumentException("Each consent item must have exactly one response");
            }
        }
        Set<Long> expectedIds = items.stream().map(EventConsentItem::getId).collect(java.util.stream.Collectors.toSet());
        if (!responsesByItem.keySet().equals(expectedIds)) {
            throw new IllegalArgumentException("A response is required for every consent item");
        }
        for (EventConsentItem item : items) {
            ConsentResponseCommand response = responsesByItem.get(item.getId());
            validateCurrentDocument(item, response);
            validateResponse(item, response);
        }
        validateSensitiveInformationConsent(items, responsesByItem);

        String safeIpAddress = truncate(ipAddress, 45);
        String safeUserAgent = truncate(userAgent, 500);
        for (EventConsentItem item : items) {
            ConsentResponseCommand response = responsesByItem.get(item.getId());
            participantConsentRepository.save(EventParticipantConsent.builder()
                    .participant(participant)
                    .consentItem(item)
                    .agreed(response.agreed())
                    .responseText(normalizeResponseText(response.responseText()))
                    .documentVersion(item.getDocumentVersion())
                    .titleSnapshot(item.getTitle())
                    .contentSnapshot(item.getContent())
                    .contentHash(item.getContentHash())
                    .respondedAt(now)
                    .ipAddress(safeIpAddress)
                    .userAgent(safeUserAgent)
                    .build());
        }
        participant.completeConsent(now);
        participantConsentDraftRepository.deleteByParticipantId(participant.getId());
        if (participant.getStatus() == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(participant.getEvent().isPaymentRequired());
        }
        participantRepository.save(participant);
        return new ParticipantConsentState(
                participant,
                items,
                participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.getId()),
                List.of()
        );
    }

    @Scheduled(fixedDelayString = "${boardbuddy.event-consent.expiration-scan-ms:60000}")
    @Transactional
    public void cancelExpiredConsentApplications() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<EventParticipant> expired = participantRepository.findExpiredForUpdate(
                ParticipantStatus.CONSENT_PENDING,
                now
        );
        expired.forEach(participant -> {
            participant.cancelForConsentDeadline(now);
            participantConsentDraftRepository.deleteByParticipantId(participant.getId());
        });
        participantRepository.saveAll(expired);
    }

    @Transactional
    public void discardDrafts(Long participantId) {
        if (participantId != null) {
            participantConsentDraftRepository.deleteByParticipantId(participantId);
        }
    }

    @Transactional(readOnly = true)
    public ManagerResponseSheet getManagerResponseSheet(Long accountId, Long eventId) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        requireEventManager(account, event);
        return buildManagerResponseSheet(account, event, false);
    }

    @Transactional
    public ManagerResponseSheet revealManagerResponseSheet(Long accountId, Long eventId, String reason) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        requireSensitiveDataManager(account, event);
        String safeReason = validateAuditReason(reason);
        recordManagerAction(account, event, "VIEW_SENSITIVE_CONSENT_RESPONSES", safeReason);
        return buildManagerResponseSheet(account, event, true);
    }

    @Transactional
    public ConsentExport exportManagerResponseSheet(
            Long accountId,
            Long eventId,
            String reason,
            boolean includeSensitive,
            Collection<Long> selectedItemIds
    ) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        requireSensitiveDataManager(account, event);
        String safeReason = validateAuditReason(reason);
        ManagerResponseSheet sheet = buildManagerResponseSheet(account, event, true);
        Set<Long> availableItemIds = sheet.items().stream().map(ManagerResponseItem::id).collect(Collectors.toSet());
        Set<Long> requestedItemIds = selectedItemIds == null || selectedItemIds.isEmpty()
                ? availableItemIds
                : new HashSet<>(selectedItemIds);
        if (!availableItemIds.containsAll(requestedItemIds)) {
            throw new IllegalArgumentException("Export fields must belong to the event response sheet");
        }
        boolean exportsSensitiveAnswers = includeSensitive && sheet.items().stream().anyMatch(item -> (
                requestedItemIds.contains(item.id())
                        && item.privacyLevel() == PrivacyLevel.SENSITIVE
                        && item.responseType() != ConsentResponseType.CHECKBOX
        ));
        if (exportsSensitiveAnswers) {
            sheet.items().stream()
                    .filter(item -> item.category() == ConsentCategory.SENSITIVE_INFORMATION)
                    .filter(item -> item.responseType() == ConsentResponseType.CHECKBOX)
                    .map(ManagerResponseItem::id)
                    .forEach(requestedItemIds::add);
        }
        List<ManagerResponseItem> exportedItems = sheet.items().stream()
                .filter(item -> requestedItemIds.contains(item.id()))
                .filter(item -> item.responseType() != ConsentResponseType.INFORMATION)
                .filter(item -> includeSensitive || item.privacyLevel() != PrivacyLevel.SENSITIVE)
                .toList();

        List<List<String>> responseRows = new ArrayList<>();
        List<String> headers = new ArrayList<>(List.of("참가자", "상태", "제출 상태", "제출 일시"));
        exportedItems.forEach(item -> headers.add(item.title()));
        responseRows.add(headers);
        for (ManagerResponseParticipant participant : sheet.participants()) {
            Map<Long, ManagerResponseAnswer> answersByItem = participant.answers().stream()
                    .collect(Collectors.toMap(ManagerResponseAnswer::consentItemId, Function.identity()));
            List<String> row = new ArrayList<>(List.of(
                    participant.displayName(),
                    participantStatusLabel(participant.status()),
                    participant.consentCompletedAt() == null ? "미제출" : "제출 완료",
                    formatDateTime(participant.consentCompletedAt())
            ));
            for (ManagerResponseItem item : exportedItems) {
                row.add(exportAnswer(item, answersByItem.get(item.id())));
            }
            responseRows.add(row);
        }

        List<List<String>> noticeRows = List.of(
                List.of("개인정보 보호 안내", "이 파일은 행사 운영 목적으로만 사용하고 이용 목적이 끝나면 안전하게 삭제해 주세요."),
                List.of("행사", event.getTitle()),
                List.of("내보낸 시각", formatDateTime(LocalDateTime.now(clock))),
                List.of("내보낸 사람 계정", String.valueOf(account.getId())),
                List.of("사유", safeReason),
                List.of("민감정보 포함", includeSensitive ? "포함" : "제외"),
                List.of("주의", "다운로드된 파일은 BoardBuddy에서 회수하거나 접근을 취소할 수 없습니다.")
        );
        byte[] workbook = xlsxWriter.write(List.of(
                new SimpleXlsxWriter.SheetData("응답 시트", responseRows),
                new SimpleXlsxWriter.SheetData("개인정보 안내", noticeRows)
        ));
        recordManagerAction(
                account,
                event,
                "EXPORT_CONSENT_RESPONSES",
                truncate(safeReason + " | fields=" + exportedItems.size() + " | sensitive=" + includeSensitive, 500)
        );
        String filename = "event-" + event.getId() + "-responses-"
                + LocalDateTime.now(clock).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".xlsx";
        return new ConsentExport(filename, workbook);
    }

    private ManagerResponseSheet buildManagerResponseSheet(Account account, Event event, boolean revealPrivateValues) {
        List<EventConsentItem> items = consentItemRepository
                .findByEventIdOrderByDisplayOrderAscIdAsc(event.getId());
        List<EventParticipant> participants = participantRepository.findByEventId(event.getId()).stream()
                .sorted(Comparator.comparing(
                        EventParticipant::getJoinedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())
                ))
                .toList();
        Set<Long> accountIds = participants.stream()
                .map(participant -> participant.getAccount().getId())
                .collect(Collectors.toSet());
        Map<Long, AccountProfile> profilesByAccountId = accountProfileRepository.findByAccountIdIn(accountIds).stream()
                .collect(Collectors.toMap(AccountProfile::getAccountId, Function.identity()));
        Map<Long, List<EventParticipantConsent>> responsesByParticipantId = participantConsentRepository
                .findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(event.getId())
                .stream()
                .collect(Collectors.groupingBy(response -> response.getParticipant().getId()));

        List<ManagerResponseItem> responseItems = items.stream()
                .map(item -> new ManagerResponseItem(
                        item.getId(),
                        item.getTitle(),
                        item.getCategory(),
                        item.getResponseType(),
                        item.isRequired(),
                        item.getDisplayOrder(),
                        privacyLevel(item)
                ))
                .toList();
        Map<Long, ManagerResponseItem> responseItemsById = responseItems.stream()
                .collect(Collectors.toMap(ManagerResponseItem::id, Function.identity()));
        List<ManagerResponseParticipant> responseParticipants = participants.stream().map(participant -> {
            AccountProfile profile = profilesByAccountId.get(participant.getAccount().getId());
            List<ManagerResponseAnswer> answers = responsesByParticipantId
                    .getOrDefault(participant.getId(), List.of())
                    .stream()
                    .map(response -> managerAnswer(
                            response,
                            responseItemsById.get(response.getConsentItem().getId()),
                            revealPrivateValues
                    ))
                    .toList();
            return new ManagerResponseParticipant(
                    participant.getId(),
                    participant.getAccount().getId(),
                    profile == null ? "이름 없음" : profile.getDisplayName(),
                    participant.getStatus(),
                    participant.getConsentCompletedAt(),
                    answers
            );
        }).toList();
        boolean canManageSensitive = canManageSensitiveData(account, event);
        return new ManagerResponseSheet(
                event.getId(),
                event.getTitle(),
                responseItems,
                responseParticipants,
                canManageSensitive,
                canManageSensitive,
                revealPrivateValues
        );
    }

    private ManagerResponseAnswer managerAnswer(
            EventParticipantConsent response,
            ManagerResponseItem item,
            boolean revealPrivateValues
    ) {
        PrivacyLevel privacyLevel = item == null ? PrivacyLevel.GENERAL : item.privacyLevel();
        boolean masked = !revealPrivateValues
                && privacyLevel != PrivacyLevel.GENERAL
                && response.getResponseText() != null;
        String responseText = masked
                ? maskResponseText(item.responseType(), privacyLevel, response.getResponseText())
                : response.getResponseText();
        return new ManagerResponseAnswer(
                response.getConsentItem().getId(),
                response.getAgreed(),
                responseText,
                masked,
                response.getRespondedAt()
        );
    }

    private PrivacyLevel privacyLevel(EventConsentItem item) {
        if (item.getCategory() == ConsentCategory.SENSITIVE_INFORMATION
                || item.getCategory() == ConsentCategory.MEDICATION_INFORMATION
                || item.getCategory() == ConsentCategory.DIETARY_ACCESSIBILITY) {
            return PrivacyLevel.SENSITIVE;
        }
        if (item.getResponseType() == ConsentResponseType.PHONE
                || item.getResponseType() == ConsentResponseType.EMAIL
                || item.getCategory() == ConsentCategory.EMERGENCY_CONTACT) {
            return PrivacyLevel.PERSONAL;
        }
        return PrivacyLevel.GENERAL;
    }

    private String maskResponseText(ConsentResponseType responseType, PrivacyLevel privacyLevel, String value) {
        if (privacyLevel == PrivacyLevel.SENSITIVE) {
            return null;
        }
        if (responseType == ConsentResponseType.EMAIL) {
            int separator = value.indexOf('@');
            return separator > 0 ? value.substring(0, 1) + "•••" + value.substring(separator) : "••••";
        }
        if (responseType == ConsentResponseType.PHONE) {
            String digits = value.replaceAll("\\D", "");
            return digits.length() >= 4 ? "•••-••••-" + digits.substring(digits.length() - 4) : "••••";
        }
        return "••••";
    }

    private String exportAnswer(ManagerResponseItem item, ManagerResponseAnswer answer) {
        if (answer == null) {
            return "-";
        }
        if (item.responseType() == ConsentResponseType.CHECKBOX) {
            return Boolean.TRUE.equals(answer.agreed()) ? "동의" : "미동의";
        }
        return answer.responseText() == null ? "-" : answer.responseText();
    }

    private String participantStatusLabel(ParticipantStatus status) {
        return switch (status) {
            case JOINED -> "참가 확정";
            case PENDING -> "승인 대기";
            case CONSENT_PENDING -> "응답 대기";
            case CANCELLED -> "취소";
            case REMOVED -> "제외";
        };
    }

    private String formatDateTime(LocalDateTime value) {
        return value == null ? "-" : value.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    private String validateAuditReason(String reason) {
        String safeReason = reason == null ? "" : reason.trim();
        if (safeReason.length() < 5 || safeReason.length() > 300) {
            throw new IllegalArgumentException("A privacy access reason between 5 and 300 characters is required");
        }
        return safeReason;
    }

    private void recordManagerAction(Account account, Event event, String actionType, String reason) {
        managerActionLogRepository.save(ManagerActionLog.builder()
                .managerAccount(account)
                .event(event)
                .actionType(actionType)
                .reason(reason)
                .build());
    }

    private boolean canManageSensitiveData(Account account, Event event) {
        return account.isPlatformAdmin()
                || Objects.equals(event.getCreatedByUserId(), account.getId())
                || organizerGroupService.canManageSensitiveResponses(account, event.getOrganizerGroup().getId());
    }

    private void requireSensitiveDataManager(Account account, Event event) {
        requireEventManager(account, event);
        if (!canManageSensitiveData(account, event)) {
            throw new ForbiddenException("Only the event creator or organizer group owner can reveal or export private responses");
        }
    }

    private Account getAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private Event getEvent(Long eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));
    }

    private void requireEventManager(Account account, Event event) {
        if (!account.isPlatformAdmin()
                && !organizerGroupService.canManageParties(account, event.getOrganizerGroup().getId())) {
            throw new ForbiddenException("You do not have permission to configure event consents");
        }
    }

    private void requireDashboardViewer(Account account, Event event) {
        if (!account.isPlatformAdmin()
                && !organizerGroupService.isMember(account, event.getOrganizerGroup().getId())) {
            throw new ForbiddenException("You do not have permission to view event consents");
        }
    }

    private String sha256(String content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private void validateCurrentDocument(EventConsentItem item, ConsentResponseCommand response) {
        if (response.documentVersion() != item.getDocumentVersion()
                || !item.getContentHash().equals(response.contentHash())) {
            throw new IllegalStateException("Consent document changed; reload the current version");
        }
    }

    private void validateSensitiveInformationConfiguration(List<ConsentItemCommand> commands) {
        boolean collectsSensitiveInformation = commands.stream().anyMatch(command -> (
                command.category() == ConsentCategory.MEDICATION_INFORMATION
                        || command.category() == ConsentCategory.DIETARY_ACCESSIBILITY
        ));
        boolean hasSeparateSensitiveConsent = commands.stream().anyMatch(command -> (
                command.category() == ConsentCategory.SENSITIVE_INFORMATION
                        && command.responseType() == ConsentResponseType.CHECKBOX
        ));
        if (collectsSensitiveInformation && !hasSeparateSensitiveConsent) {
            throw new IllegalArgumentException(
                    "Medication, health, dietary, or accessibility fields require a separate sensitive-information checkbox"
            );
        }
    }

    private void validateSensitiveInformationConsent(
            List<EventConsentItem> items,
            Map<Long, ConsentResponseCommand> responsesByItem
    ) {
        boolean providedSensitiveInformation = items.stream()
                .filter(item -> item.getCategory() == ConsentCategory.MEDICATION_INFORMATION
                        || item.getCategory() == ConsentCategory.DIETARY_ACCESSIBILITY)
                .map(item -> responsesByItem.get(item.getId()))
                .filter(Objects::nonNull)
                .anyMatch(response -> normalizeResponseText(response.responseText()) != null);
        if (!providedSensitiveInformation) {
            return;
        }
        boolean acceptedSensitiveConsent = items.stream()
                .filter(item -> item.getCategory() == ConsentCategory.SENSITIVE_INFORMATION
                        && item.getResponseType() == ConsentResponseType.CHECKBOX)
                .map(item -> responsesByItem.get(item.getId()))
                .filter(Objects::nonNull)
                .anyMatch(response -> Boolean.TRUE.equals(response.agreed()));
        if (!acceptedSensitiveConsent) {
            throw new IllegalArgumentException(
                    "Sensitive-information consent is required when health or accessibility information is provided"
            );
        }
    }

    private void validateDraftResponse(EventConsentItem item, ConsentResponseCommand response) {
        String responseText = normalizeResponseText(response.responseText());
        if (responseText != null && responseText.length() > MAX_RESPONSE_TEXT_LENGTH) {
            throw new IllegalArgumentException("Text responses must be 5000 characters or fewer");
        }
        switch (item.getResponseType()) {
            case CHECKBOX -> {
                if (responseText != null) {
                    throw new IllegalArgumentException("Checkbox draft items accept a boolean only");
                }
            }
            case TEXT, TEXTAREA, EMAIL, PHONE, NUMBER, DATE, TIME, URL -> {
                if (response.agreed() != null) {
                    throw new IllegalArgumentException("Text draft items accept text only");
                }
            }
            case INFORMATION -> {
                if (response.agreed() != null || responseText != null) {
                    throw new IllegalArgumentException("Information items do not accept a draft answer");
                }
            }
        }
    }

    private boolean isEmptyDraft(EventConsentItem item, ConsentResponseCommand response) {
        return switch (item.getResponseType()) {
            case CHECKBOX -> response.agreed() == null;
            case INFORMATION -> true;
            default -> normalizeResponseText(response.responseText()) == null;
        };
    }

    private void validateResponse(EventConsentItem item, ConsentResponseCommand response) {
        String responseText = normalizeResponseText(response.responseText());
        if (responseText != null && responseText.length() > MAX_RESPONSE_TEXT_LENGTH) {
            throw new IllegalArgumentException("Text responses must be 5000 characters or fewer");
        }

        switch (item.getResponseType()) {
            case CHECKBOX -> {
                if (response.agreed() == null || responseText != null) {
                    throw new IllegalArgumentException("Checkbox items require one boolean answer");
                }
                if (item.isRequired() && !response.agreed()) {
                    throw new IllegalArgumentException("Required consent items must be accepted");
                }
            }
            case TEXT, TEXTAREA, EMAIL, PHONE, NUMBER, DATE, TIME, URL -> {
                if (response.agreed() != null) {
                    throw new IllegalArgumentException("Text items accept text only");
                }
                if (item.isRequired() && responseText == null) {
                    throw new IllegalArgumentException("Required text items must be completed");
                }
                validateResponseTextFormat(item.getResponseType(), responseText);
            }
            case INFORMATION -> {
                if (response.agreed() != null || responseText != null) {
                    throw new IllegalArgumentException("Information items do not accept an answer");
                }
            }
        }
    }

    private void validateResponseTextFormat(ConsentResponseType responseType, String value) {
        if (value == null) {
            return;
        }
        switch (responseType) {
            case EMAIL -> {
                if (value.length() > 254 || !EMAIL_PATTERN.matcher(value).matches()) {
                    throw new IllegalArgumentException("A valid email address is required");
                }
            }
            case PHONE -> {
                long digitCount = value.chars().filter(Character::isDigit).count();
                if (value.length() > 50 || digitCount < 7 || digitCount > 15
                        || !PHONE_PATTERN.matcher(value).matches()) {
                    throw new IllegalArgumentException("A valid phone number is required");
                }
            }
            case NUMBER -> {
                try {
                    new BigDecimal(value);
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("A valid number is required");
                }
            }
            case DATE -> parseDate(value);
            case TIME -> parseTime(value);
            case URL -> validateUrl(value);
            default -> {
                // General text response types need no additional format validation.
            }
        }
    }

    private void parseDate(String value) {
        try {
            LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("A valid ISO date is required");
        }
    }

    private void parseTime(String value) {
        try {
            LocalTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("A valid ISO time is required");
        }
    }

    private void validateUrl(String value) {
        try {
            URI uri = new URI(value);
            if (value.length() > 2_000
                    || uri.getHost() == null
                    || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new IllegalArgumentException("A valid HTTP or HTTPS URL is required");
            }
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("A valid HTTP or HTTPS URL is required");
        }
    }

    private String normalizeResponseText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public record ConsentItemCommand(
            ConsentCategory category,
            String title,
            String content,
            ConsentResponseType responseType,
            boolean required,
            int displayOrder
    ) {}

    public record ConsentResponseCommand(
            Long consentItemId,
            int documentVersion,
            String contentHash,
            Boolean agreed,
            String responseText
    ) {}

    public record ConsentConfiguration(
            Integer consentWindowMinutes,
            List<EventConsentItem> items
    ) {}

    public record ParticipantConsentState(
            EventParticipant participant,
            List<EventConsentItem> items,
            List<EventParticipantConsent> responses,
            List<EventParticipantConsentDraft> drafts
    ) {}

    public enum PrivacyLevel {
        GENERAL,
        PERSONAL,
        SENSITIVE
    }

    public record ManagerResponseItem(
            Long id,
            String title,
            ConsentCategory category,
            ConsentResponseType responseType,
            boolean required,
            int displayOrder,
            PrivacyLevel privacyLevel
    ) {}

    public record ManagerResponseAnswer(
            Long consentItemId,
            Boolean agreed,
            String responseText,
            boolean masked,
            LocalDateTime respondedAt
    ) {}

    public record ManagerResponseParticipant(
            Long participantId,
            Long accountId,
            String displayName,
            ParticipantStatus status,
            LocalDateTime consentCompletedAt,
            List<ManagerResponseAnswer> answers
    ) {}

    public record ManagerResponseSheet(
            Long eventId,
            String eventTitle,
            List<ManagerResponseItem> items,
            List<ManagerResponseParticipant> participants,
            boolean canRevealSensitive,
            boolean canExport,
            boolean privateValuesRevealed
    ) {}

    public record ConsentExport(String filename, byte[] content) {}
}
