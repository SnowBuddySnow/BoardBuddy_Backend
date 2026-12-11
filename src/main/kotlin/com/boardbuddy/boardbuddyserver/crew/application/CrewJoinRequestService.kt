package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewInvitationRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * 가입 신청 불가: closes crew-search join requests while invitation links keep working. Closing
 * also turns off 무조건 승인 모드, can revoke the invitation links still in use, and settles every
 * pending application one way or the other so nobody is left waiting on a closed crew.
 */
@Service
class CrewJoinRequestService(
    private val crews: CoreCrewRepository,
    private val memberships: CrewMembershipRepository,
    private val invitations: CrewInvitationRepository,
    private val applications: MembershipApplicationRepository,
    private val crewService: CrewService,
    private val clock: Clock
) {
    @Transactional
    fun update(accountId: Long, crewId: Long, command: Command): Result {
        if (memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE).none { it.crew.id == crewId && it.hasManagerAccess() })
            throw ForbiddenException("Crew manager role required")
        val crew = crews.findById(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!command.closed) {
            crew.joinRequestsClosed = false
            return Result(closed = false)
        }
        crew.joinRequestsClosed = true
        crew.inviteLinkAutoJoinEnabled = false
        val now = LocalDateTime.now(clock)
        val revoked = if (!command.revokeInviteLinks) 0 else invitations.findAllByCrewIdAndRevokedAtIsNullAndExpiresAtAfter(crewId, now)
            .filter { it.useCount < it.maxUses }
            .onEach { it.revokedAt = now }
            .size
        var approved = 0
        var rejected = 0
        applications.findAllByCrewAndStatusOrderByCreatedAtAsc(crew, MembershipApplicationStatus.PENDING).forEach { application ->
            // Someone who cannot be approved (for example, already in another crew) is declined instead,
            // checked up front because a failed approval would roll back the whole switch.
            if (command.approvePendingApplications && crewService.canApprove(application)) {
                crewService.processApplication(accountId, crewId, application.id!!, true)
                approved++
            } else {
                crewService.processApplication(accountId, crewId, application.id!!, false)
                rejected++
            }
        }
        return Result(closed = true, revokedInviteLinks = revoked, approvedApplications = approved, rejectedApplications = rejected)
    }

    data class Command(val closed: Boolean, val revokeInviteLinks: Boolean = false, val approvePendingApplications: Boolean = false)
    data class Result(val closed: Boolean, val revokedInviteLinks: Int = 0, val approvedApplications: Int = 0, val rejectedApplications: Int = 0)
}
