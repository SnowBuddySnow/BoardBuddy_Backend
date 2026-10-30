package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerGroupInvitationStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Service
class OrganizerGroupService(
    private val accountRepository: AccountRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val crewMembershipRepository: CrewMembershipRepository,
    private val eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository,
    private val groupRepository: EventOrganizerGroupRepository,
    private val membershipRepository: EventOrganizerGroupMembershipRepository,
    private val groupCrewRepository: EventOrganizerGroupCrewRepository,
    private val invitationRepository: EventOrganizerGroupInvitationRepository,
    private val developerAccess: SchoolManagementDeveloperAccess
) {

    companion object {
        private val EVENT_MANAGER_ROLES = listOf(
            EventOrganizerGroupRole.EVENT_GROUP_OWNER,
            EventOrganizerGroupRole.EVENT_GROUP_MANAGER
        )
    }

    @Transactional
    fun create(accountId: Long, name: String): EventOrganizerGroup {
        val creator = requireAccount(accountId)
        val crewMembership = requireActiveEventManagerCrew(creator)
        val group = groupRepository.save(
            EventOrganizerGroup(
                name = name.trim()
            )
        )
        membershipRepository.save(
            EventOrganizerGroupMembership(
                eventOrganizerGroup = group,
                account = creator,
                crew = crewMembership.crew,
                role = EventOrganizerGroupRole.EVENT_GROUP_OWNER
            )
        )
        groupCrewRepository.save(
            EventOrganizerGroupCrew(
                eventOrganizerGroup = group,
                crew = crewMembership.crew
            )
        )
        return group
    }

    @Transactional(readOnly = true)
    fun listForAccount(accountId: Long): List<EventOrganizerGroup> {
        val account = requireAccount(accountId)
        if (account.isPlatformAdmin) {
            return groupRepository.findAll()
        }
        return membershipRepository.findByAccountId(accountId).map { it.eventOrganizerGroup }
    }

    @Transactional(readOnly = true)
    fun getVisibleGroup(accountId: Long, groupId: Long): EventOrganizerGroup {
        val account = requireAccount(accountId)
        val group = requireGroup(groupId)
        if (!account.isPlatformAdmin && !isMember(account, groupId)) {
            throw ForbiddenException("You do not belong to this organizer group")
        }
        return group
    }

    @Transactional(readOnly = true)
    fun requireInviteLinkManagement(accountId: Long, groupId: Long): EventOrganizerGroup {
        val account = requireAccount(accountId)
        requireCertifiedRole(
            account,
            groupId,
            listOf(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
            "Only a certified event group owner can manage invitation links"
        )
        return requireGroup(groupId)
    }

    @Transactional(readOnly = true)
    fun listMembers(accountId: Long, groupId: Long): List<EventOrganizerGroupMembership> {
        getVisibleGroup(accountId, groupId)
        return membershipRepository.findByEventOrganizerGroupId(groupId)
    }

    @Transactional(readOnly = true)
    fun getMemberDisplayName(membership: EventOrganizerGroupMembership): String {
        return accountProfileRepository.findByAccount(membership.account)
            .map { it.displayName }
            .orElse("Name unavailable")
    }

    @Transactional(readOnly = true)
    fun searchDirectAddCandidates(accountId: Long, groupId: Long, query: String?): List<DirectAddCandidate> {
        requireDeveloperAccess(accountId)
        requireGroup(groupId)
        val normalizedQuery = query?.trim() ?: ""
        if (normalizedQuery.length < 2) {
            return emptyList()
        }
        return crewMembershipRepository.searchEligibleOrganizerCandidates(
            groupId,
            normalizedQuery,
            CrewMembershipStatus.ACTIVE,
            CrewStatus.ACTIVE,
            PageRequest.of(0, 20)
        ).map { membership ->
            DirectAddCandidate(
                membership.account.id!!,
                accountProfileRepository.findByAccount(membership.account)
                    .map { it.displayName }
                    .orElse("User ${membership.account.id}"),
                membership.crew.id!!,
                membership.crew.name,
                membership.role
            )
        }
    }

    @Transactional
    fun addMemberDirectly(
        accountId: Long,
        groupId: Long,
        targetAccountId: Long,
        role: EventOrganizerGroupRole?
    ): EventOrganizerGroupMembership {
        requireDeveloperAccess(accountId)
        if (role == null || role == EventOrganizerGroupRole.EVENT_GROUP_OWNER) {
            throw IllegalArgumentException("Direct add may grant EVENT_GROUP_MANAGER or EVENT_GROUP_VIEWER only")
        }
        if (membershipRepository.existsByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)) {
            throw IllegalStateException("Manager already belongs to this organizer group")
        }

        val target = requireAccount(targetAccountId)
        val targetCrewMembership = requireActiveEventManagerCrew(target)
        val membership = membershipRepository.save(
            EventOrganizerGroupMembership(
                eventOrganizerGroup = requireGroup(groupId),
                account = target,
                crew = targetCrewMembership.crew,
                role = role
            )
        )
        ensureGroupCrew(membership.eventOrganizerGroup, targetCrewMembership)
        return membership
    }

    @Transactional(readOnly = true)
    fun listCrews(accountId: Long, groupId: Long): List<EventOrganizerGroupCrew> {
        getVisibleGroup(accountId, groupId)
        return groupCrewRepository.findByEventOrganizerGroupId(groupId)
    }

    @Transactional(readOnly = true)
    fun getCrewSnapshot(groupId: Long): List<EventOrganizerGroupCrew> {
        return groupCrewRepository.findByEventOrganizerGroupId(groupId)
    }

    @Transactional
    fun invite(
        accountId: Long,
        groupId: Long,
        targetAccountCode: String,
        proposedRole: EventOrganizerGroupRole
    ): EventOrganizerGroupInvitation {
        val inviter = requireAccount(accountId)
        requireCertifiedRole(
            inviter, groupId, listOf(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
            "Only a certified event group owner can invite managers"
        )
        if (proposedRole == EventOrganizerGroupRole.EVENT_GROUP_OWNER) {
            throw IllegalArgumentException("Invitations may grant EVENT_GROUP_MANAGER or EVENT_GROUP_VIEWER only")
        }

        val group = requireGroup(groupId)
        val target = accountRepository.findByPublicCode(targetAccountCode.trim().uppercase())
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val targetAccountId = target.id!!
        val targetCrewMembership = requireActiveEventManagerCrew(target)
        if (membershipRepository.existsByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)) {
            throw IllegalStateException("Manager already belongs to this organizer group")
        }
        if (invitationRepository.existsByEventOrganizerGroupIdAndInvitedAccountIdAndStatus(
                groupId, targetAccountId, OrganizerGroupInvitationStatus.PENDING
            )
        ) {
            throw IllegalStateException("A pending invitation already exists for this manager")
        }

        return invitationRepository.save(
            EventOrganizerGroupInvitation(
                eventOrganizerGroup = group,
                invitedAccount = target,
                invitedCrew = targetCrewMembership.crew,
                invitedByAccount = inviter,
                proposedRole = proposedRole,
                status = OrganizerGroupInvitationStatus.PENDING
            )
        )
    }

    @Transactional(readOnly = true)
    fun listPendingForAccount(accountId: Long): List<EventOrganizerGroupInvitation> {
        requireAccount(accountId)
        return invitationRepository.findByInvitedAccountIdAndStatusOrderByCreatedAtDesc(
            accountId, OrganizerGroupInvitationStatus.PENDING
        )
    }

    @Transactional(readOnly = true)
    fun listInvitations(accountId: Long, groupId: Long): List<EventOrganizerGroupInvitation> {
        getVisibleGroup(accountId, groupId)
        return invitationRepository.findByEventOrganizerGroupIdOrderByCreatedAtDesc(groupId)
    }

    @Transactional
    fun acceptInvitation(accountId: Long, invitationId: Long): EventOrganizerGroupMembership {
        val account = requireAccount(accountId)
        val invitation = invitationRepository.findByIdAndInvitedAccountId(invitationId, accountId)
            .orElseThrow { ResourceNotFoundException("Invitation not found") }
        val currentCrewMembership = requireActiveEventManagerCrew(account)
        if (currentCrewMembership.crew.id != invitation.invitedCrew.id) {
            throw IllegalStateException("Invitation crew no longer matches the manager's active crew")
        }

        invitation.accept(LocalDateTime.now())
        val membership = membershipRepository
            .findByEventOrganizerGroupIdAndAccountId(invitation.eventOrganizerGroup.id!!, accountId)
            .orElseGet {
                membershipRepository.save(
                    EventOrganizerGroupMembership(
                        eventOrganizerGroup = invitation.eventOrganizerGroup,
                        account = account,
                        crew = currentCrewMembership.crew,
                        role = invitation.proposedRole
                    )
                )
            }
        ensureGroupCrew(invitation.eventOrganizerGroup, currentCrewMembership)
        invitationRepository.save(invitation)
        return membership
    }

    @Transactional
    fun declineInvitation(accountId: Long, invitationId: Long) {
        requireAccount(accountId)
        val invitation = invitationRepository.findByIdAndInvitedAccountId(invitationId, accountId)
            .orElseThrow { ResourceNotFoundException("Invitation not found") }
        invitation.decline(LocalDateTime.now())
        invitationRepository.save(invitation)
    }

    @Transactional
    fun revokeInvitation(accountId: Long, groupId: Long, invitationId: Long) {
        val account = requireAccount(accountId)
        requireCertifiedRole(
            account, groupId, listOf(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
            "Only a certified event group owner can revoke invitations"
        )
        val invitation = invitationRepository.findById(invitationId)
            .filter { item -> item.eventOrganizerGroup.id == groupId }
            .orElseThrow { ResourceNotFoundException("Invitation not found") }
        invitation.revoke(LocalDateTime.now())
        invitationRepository.save(invitation)
    }

    @Transactional
    fun removeMember(accountId: Long, groupId: Long, targetAccountId: Long) {
        val actor = requireAccount(accountId)
        if (!actor.isPlatformAdmin) {
            requireCertifiedRole(
                actor, groupId, listOf(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
                "Only a certified event group owner or platform admin can remove members"
            )
        }
        val membership = membershipRepository
            .findByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)
            .orElseThrow { ResourceNotFoundException("Membership not found") }
        if (membership.role == EventOrganizerGroupRole.EVENT_GROUP_OWNER && !actor.isPlatformAdmin) {
            val ownerCount = membershipRepository.findByEventOrganizerGroupId(groupId)
                .count { it.role == EventOrganizerGroupRole.EVENT_GROUP_OWNER }
            if (ownerCount <= 1) {
                throw IllegalStateException("Cannot remove the last event group owner")
            }
        }

        val crewId = membership.crew?.id
        membershipRepository.delete(membership)
        membershipRepository.flush()
        if (crewId != null && !membershipRepository.existsByEventOrganizerGroupIdAndCrewId(groupId, crewId)) {
            groupCrewRepository.deleteByEventOrganizerGroupIdAndCrewId(groupId, crewId)
        }
    }

    @Transactional
    fun transferOwnership(
        accountId: Long,
        groupId: Long,
        targetAccountId: Long
    ): EventOrganizerGroupMembership {
        val currentOwner = requireAccount(accountId)
        requireCertifiedRole(
            currentOwner,
            groupId,
            listOf(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
            "Only a certified event group owner can transfer ownership"
        )
        if (accountId == targetAccountId) {
            throw IllegalArgumentException("Ownership must be transferred to another manager")
        }

        val ownerMembership = membershipRepository
            .findByEventOrganizerGroupIdAndAccountId(groupId, accountId)
            .orElseThrow { ResourceNotFoundException("Owner membership not found") }
        val targetMembership = membershipRepository
            .findByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)
            .orElseThrow { ResourceNotFoundException("Target manager membership not found") }
        if (targetMembership.role != EventOrganizerGroupRole.EVENT_GROUP_MANAGER) {
            throw IllegalArgumentException("Ownership can only be transferred to an event group manager")
        }

        val targetManager = targetMembership.account
        requireCertifiedRole(
            targetManager,
            groupId,
            listOf(EventOrganizerGroupRole.EVENT_GROUP_MANAGER),
            "Ownership can only be transferred to an active certified event group manager"
        )

        targetMembership.role = EventOrganizerGroupRole.EVENT_GROUP_OWNER
        ownerMembership.role = EventOrganizerGroupRole.EVENT_GROUP_MANAGER
        membershipRepository.saveAll(listOf(targetMembership, ownerMembership))
        return targetMembership
    }

    @Transactional(readOnly = true)
    fun requireGroup(groupId: Long): EventOrganizerGroup {
        return groupRepository.findById(groupId)
            .orElseThrow { ResourceNotFoundException("Organizer group not found") }
    }

    @Transactional(readOnly = true)
    fun canManageParties(account: Account, groupId: Long): Boolean {
        return hasCertifiedRole(account, groupId, EVENT_MANAGER_ROLES)
    }

    @Transactional(readOnly = true)
    fun canManageSensitiveResponses(account: Account, groupId: Long): Boolean {
        return account.isPlatformAdmin || hasCertifiedRole(
            account,
            groupId,
            listOf(EventOrganizerGroupRole.EVENT_GROUP_OWNER)
        )
    }

    @Transactional(readOnly = true)
    fun isMember(account: Account, groupId: Long): Boolean {
        return membershipRepository.existsByEventOrganizerGroupIdAndAccountId(groupId, account.id!!)
    }

    @Transactional(readOnly = true)
    fun membershipsFor(account: Account): List<EventOrganizerGroupMembership> {
        return membershipRepository.findByAccountId(account.id!!)
    }

    private fun ensureGroupCrew(group: EventOrganizerGroup, crewMembership: CrewMembership) {
        if (!groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(group.id!!, crewMembership.crew.id!!)) {
            groupCrewRepository.save(
                EventOrganizerGroupCrew(
                    eventOrganizerGroup = group,
                    crew = crewMembership.crew
                )
            )
        }
    }

    private fun requireCertifiedRole(
        account: Account,
        groupId: Long,
        roles: Collection<EventOrganizerGroupRole>,
        message: String
    ) {
        if (!hasCertifiedRole(account, groupId, roles)) {
            throw ForbiddenException(message)
        }
    }

    private fun hasCertifiedRole(
        account: Account,
        groupId: Long,
        roles: Collection<EventOrganizerGroupRole>
    ): Boolean {
        val organizerMembership = membershipRepository
            .findByEventOrganizerGroupIdAndAccountId(groupId, account.id!!)
            .orElse(null) ?: return false
        if (organizerMembership.crew == null) {
            return false
        }
        val activeCrewMembership = crewMembershipRepository
            .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
            .orElse(null) ?: return false
        if (activeCrewMembership.crew.id != organizerMembership.crew!!.id ||
            !activeCrewMembership.crew.isActive() ||
            !isEligibleOrganizerRepresentative(activeCrewMembership, account)
        ) {
            return false
        }
        return roles.contains(organizerMembership.role)
    }

    private fun requireActiveEventManagerCrew(account: Account): CrewMembership {
        val membership = crewMembershipRepository
            .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
            .orElseThrow { ForbiddenException("An active event manager crew membership is required") }
        if (!membership.crew.isActive() || !hasEventManagerAccess(membership, account)) {
            throw ForbiddenException("Active event-manager access is required")
        }
        return membership
    }

    private fun isEligibleOrganizerRepresentative(membership: CrewMembership, account: Account): Boolean {
        return membership.hasManagerAccess() || hasEventManagerAccess(membership, account)
    }

    private fun hasEventManagerAccess(membership: CrewMembership, account: Account): Boolean {
        return membership.role == CrewRole.CREW_CAPTAIN ||
            eventManagerAssignmentRepository.existsByCrewAndAccount(membership.crew, account)
    }

    private fun requireAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
    }

    private fun requireDeveloperAccess(accountId: Long) {
        requireAccount(accountId)
        if (!developerAccess.isDeveloper(accountId)) {
            throw ForbiddenException("Developer access is required for direct organizer group additions")
        }
    }

    data class DirectAddCandidate(
        val accountId: Long,
        val displayName: String,
        val crewId: Long,
        val crewName: String,
        val crewRole: CrewRole
    )
}
