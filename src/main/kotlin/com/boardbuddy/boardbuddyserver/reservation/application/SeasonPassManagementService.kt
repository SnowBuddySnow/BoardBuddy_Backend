package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

@Service
class SeasonPassManagementService(
    private val access: SeasonPassService,
    private val memberships: CrewMembershipRepository,
    private val profiles: AccountProfileRepository,
    private val passes: SeasonPassRepository,
    private val bookings: ReservationBookingRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun list(viewerId: Long, crewId: Long, query: String, page: Int, size: Int): Directory {
        access.requireManager(viewerId, crewId)
        require(query.length <= 50 && page in 0..100000 && size in 1..50) { "검색 범위를 확인해 주세요." }
        val result = memberships.searchPassMembers(crewId, query.trim(), PageRequest.of(page, size))
        val paygFee = access.paygNightFee(crewId)
        if (result.isEmpty) return Directory(emptyList(), result.totalElements, page, size, paygFee)
        val memberIds = result.content.map { it.id!! }
        val accountIds = result.content.map { it.account.id!! }
        val names = profiles.findByAccountIdIn(accountIds).associateBy { it.accountId }
        val byMember = passes.findAllByMembershipIdInOrderByStartsOnDesc(memberIds).groupBy { it.membership.id!! }
        val today = LocalDate.now(clock)
        val usage = bookings.summarizePassUsage(crewId, memberIds, today).associateBy { it.accountId to it.startsOn }
        val completedTotals = bookings.completedByMembers(crewId, accountIds, today).associate { it.accountId to it.completed }
        val rows = result.content.map { member ->
            val registered = byMember[member.id].orEmpty()
            val pass = registered.firstOrNull { today >= it.startsOn && today <= it.endsOn }
                ?: registered.filter { it.startsOn > today }.minByOrNull { it.startsOn } ?: registered.firstOrNull()
            val counts = pass?.let { usage[member.account.id!! to it.startsOn] }
            val committed = counts?.committed ?: 0L
            val completed = counts?.completed ?: 0L
            val summary = pass?.let { SeasonPassService.Summary(true, it.name, it.startsOn, it.endsOn, it.totalNights,
                completed, committed - completed, it.totalNights?.let { limit -> maxOf(0L, limit - committed) },
                it.passType, if (it.passType == com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.PAYG) paygFee else it.perNightFeeKrw, paygFee) }
                ?: SeasonPassService.Summary(false)
            MemberRow(member.account.id!!, names[member.account.id]?.displayName ?: "이름 미등록",
                names[member.account.id]?.studentNumber, member.role.name, summary, completedTotals[member.account.id] ?: 0L)
        }
        return Directory(rows, result.totalElements, page, size, paygFee)
    }

    @Transactional(readOnly = true)
    fun history(viewerId: Long, crewId: Long, accountId: Long, page: Int, size: Int): HistoryPage {
        if (viewerId != accountId) access.requireManager(viewerId, crewId)
        require(page in 0..100000 && size in 1..50) { "조회 범위를 확인해 주세요." }
        if (memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE).none { it.crew.id == crewId })
            throw ForbiddenException("소속 크루의 부원만 조회할 수 있습니다.")
        val result = bookings.findMemberStayHistory(crewId, accountId, PageRequest.of(page, size))
        val today = LocalDate.now(clock)
        return HistoryPage(result.content.map { HistoryItem(it.id!!, it.reservationDay.reservationDate, it.status.name, it.isStayCompleted(today)) }, result.totalElements, page, size)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun assign(managerId: Long, crewId: Long, accountIds: List<Long>, command: SeasonPassService.PassCommand): Int {
        access.requireManager(managerId, crewId)
        require(accountIds.size in 1..50 && accountIds.distinct().size == accountIds.size && accountIds.all { it > 0 }) { "한 번에 최대 50명을 선택해 주세요." }
        // Same quota mutex as booking and individual edits; deterministic order prevents batch deadlocks.
        accountIds.sorted().forEach { memberships.lockActiveMember(crewId, it).orElseThrow { ForbiddenException("소속 부원만 선택해 주세요.") } }
        accountIds.sorted().forEach { access.update(managerId, crewId, it, command) }
        return accountIds.size
    }
    data class MemberRow(val accountId: Long, val name: String, val studentNumber: String?, val role: String, val pass: SeasonPassService.Summary, val completedNights: Long)
    data class Directory(val items: List<MemberRow>, val total: Long, val page: Int, val size: Int, val paygPerNightFeeKrw: Int = 0)
    data class HistoryItem(val reservationId: Long, val date: LocalDate, val status: String, val completed: Boolean)
    data class HistoryPage(val items: List<HistoryItem>, val total: Long, val page: Int, val size: Int)
}
