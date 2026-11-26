package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.Locale

@Service
class EventPaymentService(
    private val accountRepository: AccountRepository,
    private val eventRepository: EventRepository,
    private val participantRepository: EventParticipantRepository,
    private val organizerGroupService: OrganizerGroupService,
    private val collaboration: EventCrewCollaborationService,
    private val guests: EventGuestApplicationRepository
) {

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun configure(accountId: Long, eventId: Long, command: PaymentPolicyCommand): Event {
        val account = getAccount(accountId)
        val event = eventRepository.findByIdForUpdate(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
        requireManager(account, event)

        if (participantRepository.existsByEventId(eventId) || guests.existsByEventId(eventId)) {
            throw IllegalStateException("Payment policy cannot be changed after an event has participants")
        }

        if (!command.paymentRequired) {
            event.updatePaymentPolicy(false, null, null, null, null, null, null, null, event.refundPolicy)
            return eventRepository.save(event)
        }

        if (command.participationFee == null || command.participationFee <= BigDecimal.ZERO) {
            throw IllegalArgumentException("Participation fee must be greater than zero")
        }
        if (command.participationFee.scale() > 2) {
            throw IllegalArgumentException("Participation fee supports at most two decimal places")
        }
        val currency = normalizeRequired(command.paymentCurrency, "Payment currency", 3)
            .uppercase(Locale.ROOT)
        if (!currency.matches(Regex("[A-Z]{3}"))) {
            throw IllegalArgumentException("Payment currency must be a three-letter ISO currency code")
        }
        val bankName = normalizeRequired(command.bankName, "Bank name", 100)
        val accountNumber = normalizeRequired(command.bankAccountNumber, "Bank account number", 100)
        val accountHolder = normalizeRequired(command.bankAccountHolder, "Bank account holder", 100)
        if (command.paymentDeadlineAt != null && !command.paymentDeadlineAt.isBefore(event.startsAt)) {
            throw IllegalArgumentException("Payment deadline must be before the event start time")
        }

        event.updatePaymentPolicy(
            true,
            command.participationFee,
            currency,
            bankName,
            accountNumber,
            accountHolder,
            command.paymentDeadlineAt,
            normalizeOptional(command.paymentInstructions, 20000),
            if (command.refundPolicy == null) {
                event.refundPolicy
            } else {
                normalizeOptional(command.refundPolicy, 20000)
            }
        )
        return eventRepository.save(event)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun configureRefundPolicy(accountId: Long, eventId: Long, refundPolicy: String?): Event {
        val account = getAccount(accountId)
        val event = eventRepository.findByIdForUpdate(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
        requireManager(account, event)

        val normalizedPolicy = normalizeOptional(refundPolicy, 20000)
        if (event.refundPolicy == normalizedPolicy) {
            return event
        }
        if (participantRepository.existsByEventId(eventId)) {
            throw IllegalStateException("Cancellation policy cannot be changed after an event has participants")
        }

        event.updateRefundPolicy(normalizedPolicy)
        return eventRepository.save(event)
    }

    @Transactional(readOnly = true)
    fun getParticipantPaymentInfo(accountId: Long, eventId: Long): Event {
        val account = getAccount(accountId)
        val event = getEvent(eventId)
        val joined = participantRepository.existsByEventIdAndAccountIdAndStatus(
            eventId,
            accountId,
            ParticipantStatus.JOINED
        )
        if (!joined && !canViewDashboard(account, event)) {
            throw ForbiddenException("Payment account details are available only to joined participants")
        }
        return event
    }

    @Transactional(readOnly = true)
    fun getDashboardPaymentInfo(accountId: Long, eventId: Long): Event {
        val account = getAccount(accountId)
        val event = getEvent(eventId)
        if (!canViewDashboard(account, event)) {
            throw ForbiddenException("You do not have permission to view event payment details")
        }
        return event
    }

    private fun getAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
    }

    private fun getEvent(eventId: Long): Event {
        return eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
    }

    private fun requireManager(account: Account, event: Event) {
        if (!account.isPlatformAdmin &&
            !(event.legacyOrganizerGroup?.id?.let { organizerGroupService.canManageParties(account, it) }
                ?: collaboration.managesEvent(account, event))
        ) {
            throw ForbiddenException("You do not have permission to configure event payment")
        }
    }

    private fun canViewDashboard(account: Account, event: Event): Boolean {
        return account.isPlatformAdmin ||
            (event.legacyOrganizerGroup?.id?.let { organizerGroupService.isMember(account, it) }
                ?: collaboration.managesEvent(account, event))
    }

    private fun normalizeRequired(value: String?, fieldName: String, maxLength: Int): String {
        val normalized = normalizeOptional(value, maxLength)
            ?: throw IllegalArgumentException("$fieldName is required")
        return normalized
    }

    private fun normalizeOptional(value: String?, maxLength: Int): String? {
        if (value.isNullOrBlank()) {
            return null
        }
        val normalized = value.trim()
        if (normalized.length > maxLength) {
            throw IllegalArgumentException("Text exceeds maximum length of $maxLength")
        }
        return normalized
    }

    data class PaymentPolicyCommand(
        val paymentRequired: Boolean,
        val participationFee: BigDecimal?,
        val paymentCurrency: String?,
        val bankName: String?,
        val bankAccountNumber: String?,
        val bankAccountHolder: String?,
        val paymentDeadlineAt: LocalDateTime?,
        val paymentInstructions: String?,
        val refundPolicy: String?
    )
}
