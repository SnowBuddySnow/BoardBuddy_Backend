package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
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
    private val seasonHouseService: SeasonHouseService,
    private val days: ReservationDayRepository,
    private val messages: NotificationMessageRepository,
    private val targets: NotificationAccountTargetRepository,
    private val receipts: NotificationReceiptRepository,
    private val accounts: AccountRepository,
    private val profiles: AccountProfileRepository,
    private val clock: Clock
) {
    enum class Scope {
        HOUSE,
        CREW
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun send(
        managerId: Long,
        crewId: Long,
        date: LocalDate,
        title: String,
        body: String,
        scope: Scope = Scope.HOUSE
    ): View {
        access.requireManager(managerId, crewId)
        require(title.isNotBlank() && title.length <= 120 && body.isNotBlank() && body.length <= 1000)
        val manager = accounts.findById(managerId).orElseThrow()
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        val house = link.seasonHouse
        val day = days.findBySeasonHouseAndReservationDate(house, date)
            .orElseThrow { IllegalArgumentException("확정된 숙박자가 없습니다.") }
        val confirmedBookings = day.bookings.filter { booking ->
            booking.isConfirmed() && (scope == Scope.HOUSE || booking.bookingCrew.id == crewId)
        }
        val recipients = confirmedBookings
            .map { it.participantAccount ?: it.requestedByAccount }
            .distinctBy { it.id }
        require(recipients.isNotEmpty()) { "확정된 숙박자가 없습니다." }
        val message = messages.save(
            NotificationMessage(
                type = "STAY_ANNOUNCEMENT",
                senderType = NotificationSenderType.MANAGER,
                senderAccount = manager,
                contextCrewId = if (scope == Scope.CREW) crewId else null,
                contextSeasonHouseId = if (scope == Scope.HOUSE) house.id else null,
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
        val link = seasonHouseService.findActiveLinkForCrew(crewId)
        val records = if (link != null) {
            messages.findStayAnnouncementsForCrewOrHouse(link.seasonHouse.id!!, crewId, date, PageRequest.of(0, 10))
        } else {
            messages.findByContextCrewIdAndContextDateOrderByIdDesc(crewId, date, PageRequest.of(0, 10))
        }
        return views(records)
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
            val scope = if (message.contextSeasonHouseId != null) Scope.HOUSE else Scope.CREW
            View(
                id = message.id!!,
                stayDate = message.contextDate!!,
                scope = scope,
                title = message.title,
                body = message.body,
                sentAt = message.publishedAt,
                recipients = allTargets[message.id].orEmpty().map {
                    Recipient(it.account.id!!, names[it.account.id] ?: "회원 #${it.account.id}", it.account.id in readIds)
                }
            )
        }
    }

    data class Recipient(val accountId: Long, val name: String, val read: Boolean)
    data class View(
        val id: Long,
        val stayDate: LocalDate,
        val scope: Scope = Scope.HOUSE,
        val title: String,
        val body: String,
        val sentAt: LocalDateTime,
        val recipients: List<Recipient>
    )
}
