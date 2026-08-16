package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private final EventRepository eventRepository;
    private final EventParticipantRepository participantRepository;
    private final EventConsentItemRepository consentItemRepository;
    private final EventParticipantConsentRepository participantConsentRepository;
    private final OrganizerGroupService organizerGroupService;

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
        return new ParticipantConsentState(participant, items, responses);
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
            if (response.documentVersion() != item.getDocumentVersion()
                    || !item.getContentHash().equals(response.contentHash())) {
                throw new IllegalStateException("Consent document changed; reload the current version");
            }
            validateResponse(item, response);
        }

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
        if (participant.getStatus() == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(participant.getEvent().isPaymentRequired());
        }
        participantRepository.save(participant);
        return new ParticipantConsentState(
                participant,
                items,
                participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.getId())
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
        expired.forEach(participant -> participant.cancelForConsentDeadline(now));
        participantRepository.saveAll(expired);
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
            List<EventParticipantConsent> responses
    ) {}
}
