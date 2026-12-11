package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.CleaningDraw
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.CleaningDrawRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Collections

@Service
class CleaningDrawService(
    private val access: SeasonPassService,
    private val crews: CoreCrewRepository,
    private val bookings: ReservationBookingRepository,
    private val profiles: AccountProfileRepository,
    private val draws: CleaningDrawRepository,
    private val clock: Clock
) {
    private val random = SecureRandom()
    data class Person(val accountId: Long, val name: String)
    data class DrawView(val id: Long, val date: LocalDate, val candidates: List<Person>, val winners: List<Person>,
        val createdByAccountId: Long, val createdAt: LocalDateTime, val confirmedAt: LocalDateTime?, val previousDrawId: Long?, val redrawReason: String?)
    data class DayView(val date: LocalDate, val eligibleMembers: List<Person>, val draws: List<DrawView>)
    data class PreviewCommand(val date: LocalDate, val requestKey: String, val candidateAccountIds: List<Long>, val winnerCount: Int)

    @Transactional(readOnly = true)
    fun day(managerId: Long, crewId: Long, date: LocalDate): DayView {
        access.requireManager(managerId, crewId)
        return DayView(date, people(bookings.cleaningEligibleAccountIds(crewId, date)), history(crewId, date).map(::view))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun preview(managerId: Long, crewId: Long, command: PreviewCommand): DrawView {
        lockCrew(managerId, crewId)
        require(command.requestKey.matches(Regex("[A-Za-z0-9_-]{16,64}"))) { "추첨 요청을 확인해 주세요." }
        val ids = command.candidateAccountIds.distinct().sorted()
        require(ids.size in 1..500 && ids.size == command.candidateAccountIds.size && command.winnerCount in 1..ids.size) { "대상자와 추첨 인원을 확인해 주세요." }
        draws.findByCrewIdAndRequestKey(crewId, command.requestKey)?.let { existing ->
            if (existing.createdByAccountId != managerId) throw ForbiddenException("본인의 추첨만 확정할 수 있습니다.")
            if (decode(existing.candidateAccountIds) != ids || decode(existing.winnerAccountIds).size != command.winnerCount || existing.stayDate != command.date)
                throw OptimisticLockingFailureException("Draw request changed")
            return view(existing)
        }
        requireEligible(crewId, command.date, ids)
        val shuffled = ids.toMutableList()
        Collections.shuffle(shuffled, random)
        val draw = draws.saveAndFlush(CleaningDraw(crewId = crewId, stayDate = command.date, requestKey = command.requestKey,
            candidateAccountIds = ids.joinToString(","), winnerAccountIds = shuffled.take(command.winnerCount).joinToString(","),
            createdByAccountId = managerId, createdAt = LocalDateTime.now(clock), previousDrawId = history(crewId, command.date).firstOrNull()?.id))
        return view(draw)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun confirm(managerId: Long, crewId: Long, drawId: Long, redrawReason: String?): DrawView {
        lockCrew(managerId, crewId)
        val draw = draws.findById(drawId).filter { it.crewId == crewId }.orElseThrow { ResourceNotFoundException("Draw not found") }
        if (draw.createdByAccountId != managerId) throw ForbiddenException("본인의 추첨만 확정할 수 있습니다.")
        if (draw.confirmedAt != null) return view(draw)
        val now = LocalDateTime.now(clock)
        require(now.isBefore(draw.createdAt.plusMinutes(30))) { "미리보기가 만료되었어요. 다시 추첨해 주세요." }
        if (history(crewId, draw.stayDate).firstOrNull()?.id != draw.previousDrawId) throw OptimisticLockingFailureException("A newer draw was confirmed")
        requireEligible(crewId, draw.stayDate, decode(draw.candidateAccountIds))
        val reason = redrawReason?.trim()?.takeIf { it.isNotEmpty() }
        require((reason?.length ?: 0) <= 300 && (draw.previousDrawId == null || reason != null)) { "재추첨 사유를 1~300자로 입력해 주세요." }
        draw.redrawReason = reason
        draw.confirmedAt = now
        draws.saveAndFlush(draw)
        return view(draw)
    }

    private fun lockCrew(managerId: Long, crewId: Long) {
        access.requireManager(managerId, crewId)
        // Every preview/confirm for this crew shares this lock, including first-ever draws.
        crews.findForInvitation(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
    }
    private fun requireEligible(crewId: Long, date: LocalDate, ids: List<Long>) {
        require(bookings.cleaningEligibleAccountIds(crewId, date).containsAll(ids)) { "확정 이용자 목록이 변경되었어요. 대상자를 다시 확인해 주세요." }
    }
    private fun history(crewId: Long, date: LocalDate) = draws.findAllByCrewIdAndStayDateAndConfirmedAtIsNotNullOrderByIdDesc(crewId, date)
    private fun decode(value: String) = value.split(',').map(String::toLong)
    private fun people(ids: List<Long>): List<Person> {
        val names = if (ids.isEmpty()) emptyMap() else profiles.findByAccountIdIn(ids).associate { it.accountId to it.displayName }
        return ids.map { Person(it, names[it] ?: "크루원 #$it") }
    }
    private fun view(draw: CleaningDraw) = DrawView(draw.id!!, draw.stayDate, people(decode(draw.candidateAccountIds)), people(decode(draw.winnerAccountIds)),
        draw.createdByAccountId, draw.createdAt, draw.confirmedAt, draw.previousDrawId, draw.redrawReason)
}
