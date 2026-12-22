package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.OperationPermission
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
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
    private val organizerGroupMembershipRepository: EventOrganizerGroupMembershipRepository,
    private val phoneIdentities: com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
) {

    @Transactional(readOnly = true)
    fun canManageReservations(account: Account, crew: CoreCrew): Boolean {
        return account.isPlatformAdmin || activeMembership(account, crew)
            .map { it.hasManagerAccess() }
            .orElse(false)
    }

    @Transactional(readOnly = true)
    fun listCrewMemberAccess(accountId: Long, crewId: Long): List<CrewMemberAccess> {
        val requester = requireAccount(accountId)
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!requester.isPlatformAdmin && (crew.unmanaged || activeMembership(requester, crew).isEmpty)) {
            throw ForbiddenException("An active crew membership is required")
        }
        val canSeeContacts = requester.isPlatformAdmin || activeMembership(requester, crew).map { it.hasManagerAccess() }.orElse(false)
        val memberships = membershipRepository.findAllByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE)
        val profiles = memberships.associate { it.account.id to accountProfileRepository.findByAccount(it.account).orElse(null) }
        // Managers see a phone number only for members who chose 항상 동의.
        val phones = if (!canSeeContacts) emptyMap() else {
            val sharing = profiles.filterValues { it?.phoneSharingAlways == true }.keys.filterNotNull()
            if (sharing.isEmpty()) emptyMap()
            else phoneIdentities.findAllByAccountIdIn(sharing).associate { it.account.id to it.normalizedPhoneNumber }
        }
        return memberships.map { membership ->
            CrewMemberAccess(
                membership.account.id,
                profiles[membership.account.id]?.displayName,
                membership.role,
                membership.id,
                membership.joinedAt,
                phones[membership.account.id]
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
                permissions.add(OperationPermission.CREW_MEMBERS_MANAGE)
                permissions.add(OperationPermission.PARTIES_CREATE)
                permissions.add(OperationPermission.EVENT_GROUPS_CREATE)
            }
            if (membership.role == CrewRole.CREW_CAPTAIN) {
                permissions.add(OperationPermission.CREW_MANAGERS_ASSIGN)
            }
        }
        organizerGroupMembershipRepository.findByAccountId(accountId).forEach { membership ->
            permissions.add(OperationPermission.EVENT_GROUPS_VIEW)
            val membershipCrew = membership.crew
            val activeCrewMembership = membershipCrew?.let { activeMembership(account, it).orElse(null) }
            val hasCurrentRepresentativeAccess = activeCrewMembership != null &&
                activeCrewMembership.crew.isActive() &&
                activeCrewMembership.hasManagerAccess()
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
        val membershipId: Long? = null,
        val joinedAt: java.time.LocalDateTime? = null,
        val phoneNumber: String? = null
    )
}
