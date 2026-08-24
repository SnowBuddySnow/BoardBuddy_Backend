package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class EventPaymentService {

    private final AccountRepository accountRepository;
    private final EventRepository eventRepository;
    private final EventParticipantRepository participantRepository;
    private final OrganizerGroupService organizerGroupService;

    @Transactional
    public Event configure(Long accountId, Long eventId, PaymentPolicyCommand command) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        requireManager(account, event);

        if (participantRepository.existsByEventId(eventId)) {
            throw new IllegalStateException("Payment policy cannot be changed after an event has participants");
        }

        if (!command.paymentRequired()) {
            event.updatePaymentPolicy(false, null, null, null, null, null, null, null, event.getRefundPolicy());
            return eventRepository.save(event);
        }

        if (command.participationFee() == null
                || command.participationFee().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Participation fee must be greater than zero");
        }
        if (command.participationFee().scale() > 2) {
            throw new IllegalArgumentException("Participation fee supports at most two decimal places");
        }
        String currency = normalizeRequired(command.paymentCurrency(), "Payment currency", 3)
                .toUpperCase(Locale.ROOT);
        if (!currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Payment currency must be a three-letter ISO currency code");
        }
        String bankName = normalizeRequired(command.bankName(), "Bank name", 100);
        String accountNumber = normalizeRequired(command.bankAccountNumber(), "Bank account number", 100);
        String accountHolder = normalizeRequired(command.bankAccountHolder(), "Bank account holder", 100);
        if (command.paymentDeadlineAt() != null
                && !command.paymentDeadlineAt().isBefore(event.getStartsAt())) {
            throw new IllegalArgumentException("Payment deadline must be before the event start time");
        }

        event.updatePaymentPolicy(
                true,
                command.participationFee(),
                currency,
                bankName,
                accountNumber,
                accountHolder,
                command.paymentDeadlineAt(),
                normalizeOptional(command.paymentInstructions(), 20_000),
                command.refundPolicy() == null
                        ? event.getRefundPolicy()
                        : normalizeOptional(command.refundPolicy(), 20_000)
        );
        return eventRepository.save(event);
    }

    @Transactional
    public Event configureRefundPolicy(Long accountId, Long eventId, String refundPolicy) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        requireManager(account, event);

        String normalizedPolicy = normalizeOptional(refundPolicy, 20_000);
        if (Objects.equals(event.getRefundPolicy(), normalizedPolicy)) {
            return event;
        }
        if (participantRepository.existsByEventId(eventId)) {
            throw new IllegalStateException("Cancellation policy cannot be changed after an event has participants");
        }

        event.updateRefundPolicy(normalizedPolicy);
        return eventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public Event getParticipantPaymentInfo(Long accountId, Long eventId) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        boolean joined = participantRepository.existsByEventIdAndAccountIdAndStatus(
                eventId,
                accountId,
                ParticipantStatus.JOINED
        );
        if (!joined && !canViewDashboard(account, event)) {
            throw new ForbiddenException("Payment account details are available only to joined participants");
        }
        return event;
    }

    @Transactional(readOnly = true)
    public Event getDashboardPaymentInfo(Long accountId, Long eventId) {
        Account account = getAccount(accountId);
        Event event = getEvent(eventId);
        if (!canViewDashboard(account, event)) {
            throw new ForbiddenException("You do not have permission to view event payment details");
        }
        return event;
    }

    private Account getAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private Event getEvent(Long eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));
    }

    private void requireManager(Account account, Event event) {
        if (!account.isPlatformAdmin()
                && !organizerGroupService.canManageParties(account, event.getOrganizerGroup().getId())) {
            throw new ForbiddenException("You do not have permission to configure event payment");
        }
    }

    private boolean canViewDashboard(Account account, Event event) {
        return account.isPlatformAdmin()
                || organizerGroupService.isMember(account, event.getOrganizerGroup().getId());
    }

    private String normalizeRequired(String value, String fieldName, int maxLength) {
        String normalized = normalizeOptional(value, maxLength);
        if (normalized == null) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        return normalized;
    }

    private String normalizeOptional(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException("Text exceeds maximum length of " + maxLength);
        }
        return normalized;
    }

    public record PaymentPolicyCommand(
            boolean paymentRequired,
            BigDecimal participationFee,
            String paymentCurrency,
            String bankName,
            String bankAccountNumber,
            String bankAccountHolder,
            LocalDateTime paymentDeadlineAt,
            String paymentInstructions,
            String refundPolicy
    ) {}
}
