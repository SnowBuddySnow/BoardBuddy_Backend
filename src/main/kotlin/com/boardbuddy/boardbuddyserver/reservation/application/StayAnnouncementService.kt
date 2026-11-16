package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.notification.domain.*
import com.boardbuddy.boardbuddyserver.notification.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.domain.StayAnnouncement
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.*
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

@Service
class StayAnnouncementService(
    private val access: SeasonPassService,
    private val crews: CoreCrewRepository,
    private val memberships: com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository,
    private val days: ReservationDayRepository,
    private val announcements: StayAnnouncementRepository,
    private val messages: NotificationMessageRepository,
    private val targets: NotificationAccountTargetRepository,
    private val receipts: NotificationReceiptRepository,
    private val accounts: AccountRepository,
    private val profiles: AccountProfileRepository,
    private val clock: Clock
) {
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun send(managerId: Long, crewId: Long, date: LocalDate, requestKey: String, title: String, body: String): View {
        access.requireManager(managerId, crewId)
        require(title.isNotBlank() && title.length <= 120 && body.isNotBlank() && body.length <= 1000)
        require(requestKey.length in 16..80)
        // Same stable mutex as member quota edits; duplicate HTTP retries cannot double-send.
        memberships.lockActiveMember(crewId, managerId).orElseThrow()
        val manager = accounts.findById(managerId).orElseThrow()
        val crew = crews.findById(crewId).orElseThrow()
        val prior = announcements.findByCrewIdAndRequestKey(crewId, requestKey)
        if (prior != null) {
            require(prior.stayDate == date && prior.notification.title == title.trim() && prior.notification.body == body.trim()) { "다른 공지에 사용된 요청입니다." }
            return views(listOf(prior)).single()
        }
        val day = days.findByCrewAndReservationDate(crew, date).orElseThrow { IllegalArgumentException("확정된 숙박자가 없습니다.") }
        val recipients = day.bookings.filter { it.isConfirmed() }.map { it.participantAccount ?: it.requestedByAccount }.distinctBy { it.id }
        require(recipients.isNotEmpty()) { "확정된 숙박자가 없습니다." }
        val message = messages.save(NotificationMessage(type = "STAY_ANNOUNCEMENT", senderType = NotificationSenderType.MANAGER,
            senderAccount = manager, title = title.trim(), body = body.trim(), actionUrl = "?view=my_reservations",
            publishedAt = LocalDateTime.now(clock), channels = linkedSetOf(NotificationChannel.IN_APP)))
        recipients.forEach { targets.save(NotificationAccountTarget(message, it)) }
        val record = announcements.saveAndFlush(StayAnnouncement(crewId = crewId, stayDate = date, requestKey = requestKey, notification = message))
        return views(listOf(record)).single()
    }

    @Transactional(readOnly = true)
    fun list(managerId: Long, crewId: Long, date: LocalDate): List<View> {
        access.requireManager(managerId, crewId)
        return views(announcements.findByCrewIdAndStayDateOrderByIdDesc(crewId, date, PageRequest.of(0, 10)))
    }

    private fun views(records: List<StayAnnouncement>): List<View> {
        if (records.isEmpty()) return emptyList()
        val ids = records.map { it.notification.id!! }
        val allTargets = targets.findAllByNotificationIdIn(ids).groupBy { it.notification.id }
        val allReceipts = receipts.findAllByNotification_IdIn(ids).filter { it.readAt != null }.groupBy { it.notification!!.id }
        val accountIds = allTargets.values.flatten().map { it.account.id!! }.toSet()
        val names = if (accountIds.isEmpty()) emptyMap() else profiles.findByAccountIdIn(accountIds).associate { it.accountId to it.displayName }
        return records.map { record ->
            val message = record.notification
            val readIds = allReceipts[message.id].orEmpty().map { it.account!!.id }.toSet()
            View(record.id!!, record.stayDate, message.title, message.body, message.publishedAt,
                allTargets[message.id].orEmpty().map { Recipient(it.account.id!!, names[it.account.id] ?: "회원 #${it.account.id}", it.account.id in readIds) })
        }
    }
    data class Recipient(val accountId: Long, val name: String, val read: Boolean)
    data class View(val id: Long, val stayDate: LocalDate, val title: String, val body: String, val sentAt: LocalDateTime, val recipients: List<Recipient>)
}
