package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.notification.domain.*
import com.boardbuddy.boardbuddyserver.notification.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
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
    private val days: ReservationDayRepository,
    private val messages: NotificationMessageRepository,
    private val targets: NotificationAccountTargetRepository,
    private val receipts: NotificationReceiptRepository,
    private val accounts: AccountRepository,
    private val profiles: AccountProfileRepository,
    private val clock: Clock
) {
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun send(managerId: Long, crewId: Long, date: LocalDate, title: String, body: String): View {
        access.requireManager(managerId, crewId)
        require(title.isNotBlank() && title.length <= 120 && body.isNotBlank() && body.length <= 1000)
        val manager = accounts.findById(managerId).orElseThrow()
        val crew = crews.findById(crewId).orElseThrow()
        val day = days.findByCrewAndReservationDate(crew, date).orElseThrow { IllegalArgumentException("확정된 숙박자가 없습니다.") }
        val recipients = day.bookings.filter { it.isConfirmed() }.map { it.participantAccount ?: it.requestedByAccount }.distinctBy { it.id }
        require(recipients.isNotEmpty()) { "확정된 숙박자가 없습니다." }
        val message = messages.save(
            NotificationMessage(
                type = "STAY_ANNOUNCEMENT",
                senderType = NotificationSenderType.MANAGER,
                senderAccount = manager,
                contextCrewId = crewId,
                contextDate = date,
                title = title.trim(),
                body = body.trim(),
                actionUrl = "?view=my_reservations&date=$date",
                publishedAt = LocalDateTime.now(clock),
                channels = linkedSetOf(NotificationChannel.IN_APP)
            )
        )
        recipients.forEach { targets.save(NotificationAccountTarget(message, it)) }
        return views(listOf(message)).single()
    }

    @Transactional(readOnly = true)
    fun list(managerId: Long, crewId: Long, date: LocalDate): List<View> {
        access.requireManager(managerId, crewId)
        return views(messages.findByContextCrewIdAndContextDateOrderByIdDesc(crewId, date, PageRequest.of(0, 10)))
    }

    private fun views(records: List<NotificationMessage>): List<View> {
        if (records.isEmpty()) return emptyList()
        val ids = records.mapNotNull { it.id }
        val allTargets = targets.findAllByNotificationIdIn(ids).groupBy { it.notification.id }
        val allReceipts = receipts.findAllByNotification_IdIn(ids).filter { it.readAt != null }.groupBy { it.notification!!.id }
        val accountIds = allTargets.values.flatten().map { it.account.id!! }.toSet()
        val names = if (accountIds.isEmpty()) emptyMap() else profiles.findByAccountIdIn(accountIds).associate { it.accountId to it.displayName }
        return records.map { message ->
            val readIds = allReceipts[message.id].orEmpty().map { it.account!!.id }.toSet()
            View(
                message.id!!,
                message.contextDate!!,
                message.title,
                message.body,
                message.publishedAt,
                allTargets[message.id].orEmpty().map {
                    Recipient(it.account.id!!, names[it.account.id] ?: "회원 #${it.account.id}", it.account.id in readIds)
                }
            )
        }
    }

    data class Recipient(val accountId: Long, val name: String, val read: Boolean)
    data class View(val id: Long, val stayDate: LocalDate, val title: String, val body: String, val sentAt: LocalDateTime, val recipients: List<Recipient>)
}
