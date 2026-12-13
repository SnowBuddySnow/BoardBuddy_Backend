package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class CrewCaptainTransferService(
    private val accounts: com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository,
    private val crews: CoreCrewRepository,
    private val memberships: CrewMembershipRepository,
    private val audit: ManagerActionLogRepository
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun transfer(actorId: Long, crewId: Long, targetAccountId: Long) {
        require(actorId != targetAccountId) { "다른 크루원에게 크루장을 넘겨 주세요." }
        // Join, leave and account erasure take the account mutex first. Sorted account
        // locks prevent a deleted recipient or an erasing captain from racing this handover.
        // Defer any missing recipient error until the caller's locked role is verified.
        val lockedAccountIds = listOf(actorId, targetAccountId).sorted().filter { id ->
            accounts.findForCrewJoin(id).isPresent
        }
        // Same crew mutex as developer role changes. Lock before loading any memberships,
        // then refresh both roles under row locks to reject stale/concurrent requests.
        val crew = crews.findForInvitation(crewId).orElseThrow { ResourceNotFoundException("크루를 찾을 수 없습니다.") }
        val locked = memberships.lockCaptainTransferMembers(crewId, listOf(actorId, targetAccountId))
        val actor = locked.firstOrNull { it.account.id == actorId }
        if (actorId !in lockedAccountIds || !crew.isActive() || actor == null || !actor.account.isActive() || actor.role != CrewRole.CREW_CAPTAIN) {
            throw ForbiddenException("현재 크루장만 크루장을 넘길 수 있습니다.")
        }
        val target = locked.firstOrNull { it.account.id == targetAccountId && targetAccountId in lockedAccountIds }
            ?: throw ResourceNotFoundException("현재 소속된 크루원을 선택해 주세요.")
        if (!target.account.isActive()) throw ForbiddenException("활성 계정인 크루원에게만 넘길 수 있습니다.")
        check(memberships.findAllByCrewAndStatusAndRole(crew, CrewMembershipStatus.ACTIVE, CrewRole.CREW_CAPTAIN)
            .singleOrNull()?.id == actor.id) { "크루장 정보를 다시 확인해 주세요." }
        actor.changeRole(CrewRole.CREW_MANAGER)
        target.changeRole(CrewRole.CREW_CAPTAIN)
        target.updateManagerAccess(true)
        audit.save(ManagerActionLog(managerAccount = actor.account, targetAccount = target.account,
            actionType = "CREW_CAPTAIN_TRANSFERRED",
            reason = "crew=$crewId formerCaptain=$actorId:CREW_MANAGER newCaptain=$targetAccountId:CREW_CAPTAIN"))
    }
}
