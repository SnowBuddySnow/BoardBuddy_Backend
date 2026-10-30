package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.OperationPermission
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.EnumSet
import java.util.Optional

@Service
class CrewPermissionService(
    private val accountRepository: AccountRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val crewRepository: CoreCrewRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository,
    private val organizerGroupMembershipRepository: EventOrganizerGroupMembershipRepository
) {

    @Transactional(readOnly = true)
    fun canManageReservations(account: Account, crew: CoreCrew): Boolean {
        return account.isPlatformAdmin || activeMembership(account, crew)
            .map { it.hasManagerAccess() }
            .orElse(false)
    }

    @Transactional(readOnly = true)
    fun isEventManager(account: Account, crew: CoreCrew): Boolean {
        if (account.isPlatformAdmin) {
            return true
        }
        return crew.isActive() && activeMembership(account, crew)
            .map { membership ->
                membership.role == CrewRole.CREW_CAPTAIN ||
                    eventManagerAssignmentRepository.existsByCrewAndAccount(crew, account)
            }
            .orElse(false)
    }

    @Transactional(readOnly = true)
    fun canAssignEventManagers(account: Account, crew: CoreCrew): Boolean {
        return account.isPlatformAdmin || activeMembership(account, crew)
            .map { it.role == CrewRole.CREW_CAPTAIN }
            .orElse(false)
    }

    @Transactional
    fun grantEventManager(actorId: Long, crewId: Long, targetAccountId: Long): CrewEventManagerAssignment {
        val actor = requireAccount(actorId)
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!canAssignEventManagers(actor, crew)) {
            throw ForbiddenException("Only the crew captain can assign event managers")
        }
        val target = requireAccount(targetAccountId)
        if (activeMembership(target, crew).isEmpty) {
            throw IllegalArgumentException("Event manager must be an active crew member")
        }
        return eventManagerAssignmentRepository.findByCrewAndAccount(crew, target)
            .orElseGet {
                eventManagerAssignmentRepository.save(
                    CrewEventManagerAssignment(
                        crew = crew,
                        account = target,
                        grantedByAccount = actor
                    )
                )
            }
    }

    @Transactional
    fun revokeEventManager(actorId: Long, crewId: Long, targetAccountId: Long) {
        val actor = requireAccount(actorId)
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!canAssignEventManagers(actor, crew)) {
            throw ForbiddenException("Only the crew captain can remove event managers")
        }
        eventManagerAssignmentRepository.findByCrewAndAccount(crew, requireAccount(targetAccountId))
            .ifPresent { eventManagerAssignmentRepository.delete(it) }
    }

    @Transactional(readOnly = true)
    fun listCrewMemberAccess(accountId: Long, crewId: Long): List<CrewMemberAccess> {
        val requester = requireAccount(accountId)
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!requester.isPlatformAdmin && activeMembership(requester, crew).isEmpty) {
            throw ForbiddenException("An active crew membership is required")
        }
        return membershipRepository.findAllByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE).map { membership ->
            CrewMemberAccess(
                membership.account.id,
                accountProfileRepository.findByAccount(membership.account)
                    .map { it.displayName }
                    .orElse(null),
                membership.role,
                membership.role == CrewRole.CREW_CAPTAIN ||
                    eventManagerAssignmentRepository.existsByCrewAndAccount(crew, membership.account)
            )
        }
    }

    @Transactional(readOnly = true)
    fun permissionsFor(account: Account): Set<OperationPermission> {
        if (account.isPlatformAdmin) {
            return EnumSet.allOf(OperationPermission::class.java)
        }
        val permissions = EnumSet.noneOf(OperationPermission::class.java)
        val accountId = account.id ?: return permissions
        val memberships = membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
        for (membership in memberships) {
            if (!membership.crew.isActive()) continue
            if (membership.hasManagerAccess()) {
                permissions.add(OperationPermission.RESERVATIONS_MANAGE)
            }
            if (membership.role == CrewRole.CREW_CAPTAIN) {
                permissions.add(OperationPermission.CREW_MEMBERS_MANAGE)
                permissions.add(OperationPermission.CREW_EVENT_MANAGERS_ASSIGN)
                permissions.add(OperationPermission.PARTIES_CREATE)
                permissions.add(OperationPermission.EVENT_GROUPS_CREATE)
            }
        }
        for (assignment in eventManagerAssignmentRepository.findByAccountId(accountId)) {
            if (assignment.crew.isActive() && activeMembership(account, assignment.crew).isPresent) {
                permissions.add(OperationPermission.PARTIES_CREATE)
                permissions.add(OperationPermission.EVENT_GROUPS_CREATE)
            }
        }
        organizerGroupMembershipRepository.findByAccountId(accountId).forEach { membership ->
            permissions.add(OperationPermission.EVENT_GROUPS_VIEW)
            val membershipCrew = membership.crew
            val activeCrewMembership = membershipCrew?.let { activeMembership(account, it).orElse(null) }
            val hasCurrentRepresentativeAccess = activeCrewMembership != null &&
                activeCrewMembership.crew.isActive() &&
                (activeCrewMembership.hasManagerAccess() ||
                    activeCrewMembership.role == CrewRole.CREW_CAPTAIN ||
                    eventManagerAssignmentRepository.existsByCrewAndAccount(activeCrewMembership.crew, account))
            if (hasCurrentRepresentativeAccess &&
                (membership.role == EventOrganizerGroupRole.EVENT_GROUP_OWNER ||
                    membership.role == EventOrganizerGroupRole.EVENT_GROUP_MANAGER)
            ) {
                permissions.add(OperationPermission.EVENT_GROUPS_MANAGE)
                permissions.add(OperationPermission.PARTIES_CREATE)
                permissions.add(OperationPermission.PARTIES_MANAGE)
            }
        }
        return permissions
    }

    private fun activeMembership(account: Account, crew: CoreCrew): Optional<CrewMembership> {
        return membershipRepository.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
    }

    private fun requireAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
    }

    data class CrewMemberAccess(
        val accountId: Long?,
        val displayName: String?,
        val crewRole: CrewRole,
        val eventManager: Boolean
    )
}
