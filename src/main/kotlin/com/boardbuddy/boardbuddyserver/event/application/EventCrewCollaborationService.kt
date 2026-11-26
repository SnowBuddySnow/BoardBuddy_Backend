package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitation
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus.ACCEPTED
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus.DECLINED
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus.PENDING
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventCrewInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class EventCrewCollaborationService(
    private val accounts: AccountRepository,
    private val crews: CoreCrewRepository,
    private val memberships: CrewMembershipRepository,
    private val events: EventRepository,
    private val invitations: EventCrewInvitationRepository,
    private val allowedCrews: EventAllowedCrewRepository,
    private val actionLogs: ManagerActionLogRepository
) {
    fun managesCrew(account: Account, crew: CoreCrew): Boolean =
        crew.isActive() && memberships.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
            .map { it.hasManagerAccess() }.orElse(false)

    fun managesEvent(account: Account, event: Event): Boolean {
        if (!event.organizerGroup.crewHosted) return false
        val root = event.parentEvent ?: event
        val host = root.hostCrew ?: return false
        return managesCrew(account, host) || acceptedCrew(root)?.let { managesCrew(account, it) } == true
    }

    fun requireHostCrew(account: Account, crewId: Long): CoreCrew {
        val crew = crews.findById(crewId).filter { it.isActive() }
            .orElseThrow { ResourceNotFoundException("Active host crew not found") }
        if (!account.isPlatformAdmin && !managesCrew(account, crew)) {
            throw ForbiddenException("Only active crew managers can create events for this crew")
        }
        return crew
    }

    fun acceptedCrew(event: Event): CoreCrew? =
        invitations.findByEventIdAndStatus((event.parentEvent ?: event).id!!, ACCEPTED)?.crew

    @Transactional(readOnly = true)
    fun list(accountId: Long, eventId: Long): List<InvitationView> {
        val actor = account(accountId)
        val event = directEvent(events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") })
        if (!actor.isPlatformAdmin && !managesEvent(actor, event)) {
            throw ForbiddenException("Event management permission required")
        }
        return invitations.findByEventIdOrderByIdDesc(eventId).map(::view)
    }

    @Transactional(readOnly = true)
    fun incoming(accountId: Long): List<InvitationView> {
        val crewIds = memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .filter { it.hasManagerAccess() && it.crew.isActive() }.map { it.crew.id!! }
        if (crewIds.isEmpty()) return emptyList()
        return invitations.findByCrewIdInAndStatusOrderByIdDesc(crewIds, PENDING)
            .filter { it.event.status != EventStatus.CANCELLED }.map(::view)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun invite(accountId: Long, eventId: Long, crewId: Long): InvitationView {
        val actor = account(accountId)
        val event = lockDirectEvent(eventId)
        if (!actor.isPlatformAdmin && !managesEvent(actor, event)) {
            throw ForbiddenException("Event management permission required")
        }
        require(event.hostCrew!!.id != crewId) { "The host crew already manages the event" }
        val existing = invitations.findByEventIdAndCrewId(eventId, crewId)
        if (existing != null && existing.status != DECLINED) return view(existing)
        check(invitations.findByEventIdAndStatus(eventId, ACCEPTED) == null &&
            invitations.findByEventIdAndStatus(eventId, PENDING) == null) {
            "This event already has a collaborating crew or pending invitation"
        }
        val crew = crews.findById(crewId).filter { it.isActive() }
            .orElseThrow { ResourceNotFoundException("Active invited crew not found") }
        check(existing == null) { "This crew already declined the invitation" }
        val invitation = invitations.save(EventCrewInvitation(event = event, crew = crew))
        audit(actor, invitation)
        return view(invitation)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun respond(accountId: Long, eventId: Long, invitationId: Long, accept: Boolean): InvitationView {
        val actor = account(accountId)
        val event = lockDirectEvent(eventId)
        val invitation = invitations.findById(invitationId).filter { it.event.id == eventId }
            .orElseThrow { ResourceNotFoundException("Event crew invitation not found") }
        if (!managesCrew(actor, invitation.crew)) {
            throw ForbiddenException("Only an active manager of the invited crew can respond")
        }
        val target = if (accept) ACCEPTED else DECLINED
        if (invitation.status == target) return view(invitation)
        check(invitation.status == PENDING) { "This invitation has already been answered" }
        invitation.status = target
        if (accept) {
            (listOf(event) + events.findByParentEventIdOrderByIdAsc(eventId)).forEach { memberEvent ->
                val crew = invitation.crew
                if (memberEvent.visibilityType == VisibilityType.CREW_LIMITED &&
                    (!memberEvent.isKusbfAssociated() || crew.isKusbfAssociated())) {
                    allowedCrews.save(EventAllowedCrew(event = memberEvent, crew = crew))
                }
            }
        }
        audit(actor, invitation)
        return view(invitation)
    }

    private fun directEvent(event: Event): Event {
        check(event.organizerGroup.crewHosted && event.parentEvent == null && event.hostCrew != null) {
            "Crew invitations are available for events hosted directly by a crew"
        }
        return event
    }

    private fun lockDirectEvent(eventId: Long): Event {
        val event = directEvent(events.findByIdForUpdate(eventId).orElseThrow { ResourceNotFoundException("Event not found") })
        check(event.status != EventStatus.CANCELLED) { "This event has been cancelled" }
        return event
    }

    private fun account(id: Long): Account =
        accounts.findById(id).orElseThrow { ResourceNotFoundException("Account not found") }

    private fun audit(actor: Account, invitation: EventCrewInvitation) {
        actionLogs.save(ManagerActionLog(managerAccount = actor, event = invitation.event,
            actionType = "EVENT_CREW_INVITATION_${invitation.status.name}", reason = "Crew ${invitation.crew.id}"))
    }

    private fun view(invitation: EventCrewInvitation) = InvitationView(
        invitation.id!!, invitation.event.id!!, invitation.event.title, invitation.event.hostCrew!!.name,
        invitation.crew.id!!, invitation.crew.name, invitation.status
    )

    data class InvitationView(
        val id: Long,
        val eventId: Long,
        val eventTitle: String,
        val hostCrewName: String,
        val crewId: Long,
        val crewName: String,
        val status: EventCrewInvitationStatus
    )
}
