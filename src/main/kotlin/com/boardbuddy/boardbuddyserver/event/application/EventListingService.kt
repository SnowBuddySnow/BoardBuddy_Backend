package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** To-one fetches and batch aggregates keep query count independent of page size. */
@Service
class EventListingService(
    private val accounts: AccountRepository,
    private val events: EventRepository,
    private val participants: EventParticipantRepository,
    private val guests: EventGuestApplicationRepository,
    private val nonMembers: EventNonMemberParticipantRepository? = null,
    private val collaboration: EventCrewCollaborationService? = null
) {
    companion object {
        val VISIBLE_STATUSES = listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING,
            ParticipantStatus.CONSENT_PENDING, ParticipantStatus.CANCELLED)
    }

    data class Entry(
        val event: Event,
        val joinedCount: Long,
        val currentUserStatus: ParticipantStatus?,
        val groupizeAdmissionAllowed: Boolean?,
        val coHostCrew: CoreCrew? = null
    )
    data class Listing(val items: List<Entry>, val hasNext: Boolean)

    @Transactional(readOnly = true)
    fun list(accountId: Long, dashboard: Boolean, pageable: Pageable): Listing {
        val account = accounts.findById(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        val page = events.findVisible(accountId, account.isPlatformAdmin, dashboard, VISIBLE_STATUSES, pageable)
        if (page.isEmpty) return Listing(emptyList(), false)
        val ids = page.content.map { it.id!! }
        val parentIds = page.content.mapNotNull { it.parentEvent?.id }
        val crewHostedRootIds = page.content
            .map { it.parentEvent ?: it }
            .filter { it.hostCrew != null }
            .mapNotNull { it.id }
            .distinct()
        val counts = participants.occupancyForEvents(ids, GroupizeService.ACTIVE_POOL).associate { it.eventId to it.occupied }
        val guestCounts = guests.occupancy(ids, ParticipantStatus.JOINED).associate { it.eventId to it.occupied }
        val nonMemberCounts = nonMembers?.occupancy(ids, ParticipantStatus.JOINED)?.associate { it.eventId to it.occupied } ?: emptyMap()
        val coHosts = if (crewHostedRootIds.isEmpty()) emptyMap()
            else collaboration?.acceptedCrewsByRootEventId(crewHostedRootIds) ?: emptyMap()
        val statuses = participants.findByAccountIdAndEventIdIn(accountId, (ids + parentIds).distinct())
            .associate { it.event.id!! to it.status }
        val assigned = if (parentIds.isEmpty()) emptySet() else participants.assignedChildIds(accountId, ids).toSet()
        return Listing(page.content.map { event ->
            val rootId = (event.parentEvent ?: event).id!!
            Entry(
                event,
                (counts[event.id] ?: 0) + (guestCounts[event.id] ?: 0) + (nonMemberCounts[event.id] ?: 0),
                statuses[event.id],
                event.parentEvent?.let { parent ->
                    event.id in assigned && statuses[parent.id] in listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING)
                },
                coHosts[rootId]
            )
        }, page.hasNext())
    }
}
