package com.boardbuddy.boardbuddyserver.developer.application

import com.boardbuddy.boardbuddyserver.account.application.UserAdminService
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService
import com.boardbuddy.boardbuddyserver.crew.application.CrewInvitationService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.developer.domain.DeveloperScope
import com.boardbuddy.boardbuddyserver.developer.infrastructure.DeveloperOperationAuditRepository
import org.springframework.data.domain.PageRequest
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** Explicit operations only. Every successful read and write has durable actor attribution. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class DeveloperOperationsService(
    private val access: DeveloperAccessService,
    private val users: UserAdminService,
    private val accounts: AccountRepository,
    private val crews: CoreCrewRepository,
    private val members: CrewMembershipRepository,
    private val crewAdmin: CrewAdminService,
    private val invitations: CrewInvitationService,
    private val invitationRepository: CrewInvitationRepository,
    private val audits: DeveloperOperationAuditRepository,
    private val clock: java.time.Clock
) {
    fun searchUsers(auth: Authentication, query: String, limit: Int): List<UserAdminService.UserAdminSummary> {
        val actor = access.authorize(auth, DeveloperScope.USER_READ)
        require(query.length <= 100 && limit in 1..50) { "Invalid query or limit" }
        val result = users.search(actor.accountId, query, limit)
        readAudit(actor, "USER_SEARCH", "USER", "search")
        return result
    }

    fun searchCrews(auth: Authentication, query: String, page: Int, limit: Int): List<CrewView> {
        val actor = access.authorize(auth, DeveloperScope.CREW_READ)
        require(query.length <= 100) { "Query is too long" }
        val result = crews.searchForDeveloper(query.trim(), page(page, limit)).map(CrewView::from)
        readAudit(actor, "CREW_SEARCH", "CREW", "search")
        return result
    }

    fun getCrew(auth: Authentication, crewId: Long): CrewView {
        val actor = access.authorize(auth, DeveloperScope.CREW_READ)
        val result = CrewView.from(crew(crewId))
        readAudit(actor, "CREW_READ", "CREW", crewId.toString())
        return result
    }

    fun crewMembers(auth: Authentication, crewId: Long, page: Int, limit: Int): List<MemberView> {
        val actor = access.authorize(auth, DeveloperScope.CREW_READ)
        crew(crewId)
        val result = members.findAllByCrewIdAndStatusOrderByIdAsc(crewId, CrewMembershipStatus.ACTIVE, page(page, limit))
            .map { MemberView(it.id!!, it.account.id!!, it.account.publicCode!!, it.role, it.hasManagerAccess()) }
        readAudit(actor, "CREW_MEMBERS_READ", "CREW", crewId.toString())
        return result
    }

    fun createCrew(auth: Authentication, requesterId: Long, expectedUserCode: String, name: String, reason: String): CrewView {
        val actor = access.authorize(auth, DeveloperScope.CREW_WRITE)
        checkUser(requesterId, expectedUserCode)
        require(name.trim().length in 1..50) { "Crew name must contain 1 to 50 characters" }
        val result = CrewView.from(crewAdmin.create(requesterId, CrewAdminService.CreateCrewCommand(name, null)))
        access.audit(actor, "CREW_CREATE", "CREW", result.id.toString(), reason, null, result)
        return result
    }

    fun updateCrew(auth: Authentication, crewId: Long, expectedCode: String, name: String?, autoJoin: Boolean?,
        verifiedAutoJoin: Boolean?, requestsClosed: Boolean?, reason: String): CrewView {
        val actor = access.authorize(auth, DeveloperScope.CREW_WRITE)
        val crew = checkedCrew(crewId, expectedCode)
        val before = CrewView.from(crew)
        require(name != null || autoJoin != null || verifiedAutoJoin != null || requestsClosed != null) { "At least one change is required" }
        if (name != null) {
            val normalized = name.trim()
            require(normalized.length in 1..50) { "Invalid crew name" }
            if (!crew.name.equals(normalized, true)) {
                val duplicate = if (crew.affiliatedSchool == null)
                    crews.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(normalized, CrewApprovalStatus.REJECTED)
                else crews.existsByAffiliatedSchoolAndNameIgnoreCase(crew.affiliatedSchool, normalized)
                check(!duplicate) { "A crew with this name already exists" }
            }
            crew.name = normalized
        }
        check(!crew.unmanaged || (autoJoin == null && verifiedAutoJoin == null && requestsClosed == null)) {
            "Assign a captain before changing join policies"
        }
        autoJoin?.let { crew.inviteLinkAutoJoinEnabled = it }
        verifiedAutoJoin?.let { crew.verifiedSchoolAutoJoinEnabled = it }
        requestsClosed?.let { crew.joinRequestsClosed = it }
        val after = CrewView.from(crew)
        access.audit(actor, "CREW_UPDATE", "CREW", crewId.toString(), reason, before, after)
        return after
    }

    fun reviewCrew(auth: Authentication, crewId: Long, expectedCode: String, decision: CrewAdminService.CrewApprovalDecision, reason: String): CrewView {
        val actor = access.authorize(auth, DeveloperScope.CREW_WRITE)
        // Share the requester account lock with creation and joining before locking the crew. The crew entity must
        // not be loaded before its own lock, or the decision below would be made on a stale copy.
        crews.findRequesterId(crewId)?.let { accounts.findForCrewJoin(it).orElseThrow() }
        val before = CrewView.from(checkedCrew(crewId, expectedCode))
        val after = CrewView.from(crewAdmin.review(actor.accountId, crewId, CrewAdminService.ReviewCrewCommand(decision, reason)))
        access.audit(actor, "CREW_REVIEW", "CREW", crewId.toString(), reason, before, after)
        return after
    }

    fun affiliateSchool(auth: Authentication, crewId: Long, expectedCode: String, schoolId: Long, reason: String): CrewView {
        val actor = access.authorize(auth, DeveloperScope.CREW_WRITE)
        val before = CrewView.from(checkedCrew(crewId, expectedCode))
        val after = CrewView.from(crewAdmin.affiliateSchool(actor.accountId, crewId, schoolId))
        access.audit(actor, "CREW_AFFILIATE_SCHOOL", "CREW", crewId.toString(), reason, before, after)
        return after
    }

    fun updateUser(auth: Authentication, accountId: Long, expectedCode: String, reason: String, command: UserChange): UserAdminService.UserAdminSummary {
        val actor = access.authorize(auth, DeveloperScope.USER_WRITE)
        checkUser(accountId, expectedCode)
        // Serialize with other developer crew-role transfers, which may change multiple members.
        if (command is UserChange.Role) crews.findForInvitation(command.crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        if (command is UserChange.Manager) crews.findForInvitation(command.crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        val before = userSnapshot(users.search(actor.accountId, accountId.toString(), 1).single())
        // Making someone captain demotes the current captain; both accounts' role changes belong in the audit.
        val demoted = if (command is UserChange.Role && command.role == CrewRole.CREW_CAPTAIN)
            members.findAllByCrewIdAndStatus(command.crewId, CrewMembershipStatus.ACTIVE)
                .filter { it.role == CrewRole.CREW_CAPTAIN && it.account.id != accountId } else emptyList()
        val demotedBefore = demoted.map { roleChange(it.account.id!!, it.role) }
        val after = when (command) {
            is UserChange.Role -> users.updateCrewRole(actor.accountId, accountId, command.crewId, command.role)
            is UserChange.Manager -> users.updateCrewManager(actor.accountId, accountId, command.crewId, command.enabled)
            is UserChange.PlatformAdmin -> users.updatePlatformAdmin(actor.accountId, accountId, command.enabled)
            is UserChange.Student -> users.convertToStudent(actor.accountId, accountId, command.name, command.schoolId, command.studentNumber)
            is UserChange.Approve -> users.approveCrewApplication(actor.accountId, accountId, command.applicationId)
        }
        val afterState = if (demoted.isEmpty()) userSnapshot(after)
            else userSnapshot(after) + ("demotedCaptains" to demoted.map { roleChange(it.account.id!!, it.role) })
        val beforeState = if (demoted.isEmpty()) before else before + ("demotedCaptains" to demotedBefore)
        access.audit(actor, "USER_" + command.javaClass.simpleName.uppercase(), "USER", accountId.toString(), reason, beforeState, afterState)
        return after
    }

    fun listInvitations(auth: Authentication, crewId: Long): List<CrewInvitationService.InvitationView> {
        val actor = access.authorize(auth, DeveloperScope.INVITATION_READ)
        crew(crewId)
        val result = invitationRepository.findAllByCrewIdOrderByCreatedAtDesc(crewId, PageRequest.of(0, 50)).map(CrewInvitationService.InvitationView::from)
        readAudit(actor, "INVITATION_LIST", "CREW", crewId.toString())
        return result
    }

    fun createInvitation(auth: Authentication, crewId: Long, expectedCode: String, managerId: Long, hours: Int, maxUses: Int, reason: String): CrewInvitationService.Created {
        val actor = access.authorize(auth, DeveloperScope.INVITATION_WRITE)
        accounts.findForCrewJoin(managerId).orElseThrow { ResourceNotFoundException("Manager account not found") }
        checkedCrew(crewId, expectedCode)
        // Explicit manager of record: all existing membership, active-crew, lifetime and use-limit checks apply.
        val result = invitations.create(managerId, crewId, hours, maxUses)
        access.audit(actor, "INVITATION_CREATE", "CREW", crewId.toString(), reason, null,
            mapOf("invitation" to result.invitation, "managerAccountId" to managerId))
        return result
    }

    fun revokeInvitation(auth: Authentication, crewId: Long, expectedCode: String, invitationId: String, reason: String): CrewInvitationService.InvitationView {
        val actor = access.authorize(auth, DeveloperScope.INVITATION_WRITE)
        checkedCrew(crewId, expectedCode)
        val invitation = invitationRepository.findForUpdate(invitationId).filter { it.crew.id == crewId }
            .orElseThrow { ResourceNotFoundException("Invitation not found") }
        val before = CrewInvitationService.InvitationView.from(invitation)
        // Revocation is a developer operation even when the original manager has left the crew.
        if (invitation.revokedAt == null) invitation.revokedAt = java.time.LocalDateTime.now(clock)
        val after = CrewInvitationService.InvitationView.from(invitation)
        access.audit(actor, "INVITATION_REVOKE", "CREW", crewId.toString(), reason, before, after)
        return after
    }

    fun auditLog(auth: Authentication, beforeId: Long, limit: Int): List<com.boardbuddy.boardbuddyserver.developer.domain.DeveloperOperationAudit> {
        val actor = access.authorize(auth, DeveloperScope.AUDIT_READ)
        require(beforeId > 0 && limit in 1..100) { "Invalid audit cursor or limit" }
        val result = audits.findAllByIdLessThanOrderByIdDesc(beforeId, PageRequest.of(0, limit))
        readAudit(actor, "AUDIT_READ", "AUDIT", beforeId.toString())
        return result
    }

    private fun checkUser(id: Long, expectedCode: String) {
        val account = accounts.findForCrewJoin(id).orElseThrow { ResourceNotFoundException("Account not found") }
        check(account.publicCode == expectedCode) { "Target user code changed or does not match" }
    }
    private fun crew(id: Long) = crews.findById(id).orElseThrow { ResourceNotFoundException("Crew not found") }
    private fun checkedCrew(id: Long, code: String): CoreCrew {
        val crew = crews.findForInvitation(id).orElseThrow { ResourceNotFoundException("Crew not found") }
        check(crew.publicCode == code) { "Target crew code does not match" }
        return crew
    }
    private fun page(page: Int, limit: Int): PageRequest {
        require(page in 0..10000 && limit in 1..100) { "Invalid page or limit" }
        return PageRequest.of(page, limit)
    }
    private fun readAudit(actor: DeveloperActor, operation: String, type: String, id: String) =
        access.audit(actor, operation, type, id, "Read operation", null, null)
    private fun roleChange(accountId: Long, role: CrewRole) = mapOf("accountId" to accountId, "role" to role)
    // Personal names, student numbers and bearer tokens never enter audit snapshots.
    private fun userSnapshot(user: UserAdminService.UserAdminSummary) = mapOf("accountId" to user.accountId,
        "status" to user.accountStatus, "userType" to user.userType, "platformAdmin" to user.isPlatformAdmin,
        "memberships" to user.crewMemberships, "applications" to user.crewApplications)

    data class CrewView(val id: Long, val crewCode: String, val name: String, val schoolId: Long?, val schoolName: String?,
        val status: CrewStatus, val approvalStatus: CrewApprovalStatus, val requesterAccountId: Long?,
        val inviteLinkAutoJoinEnabled: Boolean, val verifiedSchoolAutoJoinEnabled: Boolean, val joinRequestsClosed: Boolean) {
        companion object { fun from(c: CoreCrew) = CrewView(c.id!!, c.publicCode!!, c.name, c.affiliatedSchool?.id,
            c.affiliatedSchool?.name, c.status, c.approvalStatus, c.requestedBy?.id,
            c.inviteLinkAutoJoinEnabled, c.verifiedSchoolAutoJoinEnabled, c.joinRequestsClosed) }
    }
    data class MemberView(val membershipId: Long, val accountId: Long, val userCode: String, val role: CrewRole, val managerAccess: Boolean)
    sealed interface UserChange {
        data class Role(val crewId: Long, val role: CrewRole) : UserChange
        data class Manager(val crewId: Long, val enabled: Boolean) : UserChange
        data class PlatformAdmin(val enabled: Boolean) : UserChange
        data class Student(val name: String, val schoolId: Long, val studentNumber: String) : UserChange
        data class Approve(val applicationId: Long) : UserChange
    }
}
