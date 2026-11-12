package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.event.domain.Event
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** One user save commits all event settings, or none. Existing service authorization still applies. */
@Service
class EventConfigurationService(
    private val events: EventService,
    private val consents: EventConsentService,
    private val payments: EventPaymentService
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(accountId: Long, command: EventService.CreateEventCommand, window: Int?,
               items: List<EventConsentService.ConsentItemCommand>, refundPolicy: String?): Event {
        val event = events.createEvent(accountId, command)
        configure(accountId, event.id!!, window, items, refundPolicy)
        return event
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun update(accountId: Long, eventId: Long, command: EventService.UpdateEventCommand, window: Int?,
               items: List<EventConsentService.ConsentItemCommand>, refundPolicy: String?): Event {
        val event = events.updateEvent(accountId, eventId, command)
        configure(accountId, eventId, window, items, refundPolicy)
        return event
    }

    private fun configure(accountId: Long, eventId: Long, window: Int?,
                          items: List<EventConsentService.ConsentItemCommand>, refundPolicy: String?) {
        consents.configure(accountId, eventId, window, items)
        payments.configureRefundPolicy(accountId, eventId, refundPolicy)
    }
}
