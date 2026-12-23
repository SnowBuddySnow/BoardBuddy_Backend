package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationCrewTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationGlobalTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationReceipt
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationCrewTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationGlobalTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationReceiptRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.context.event.EventListener
import com.boardbuddy.boardbuddyserver.crew.application.CrewApplicationResolved
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.util.LinkedHashSet
import java.util.function.Function
import java.util.stream.Collectors

@Service
class NotificationService(
    private val messages: NotificationMessageRepository,
    private val receipts: NotificationReceiptRepository,
    private val globalTargets: NotificationGlobalTargetRepository,
    private val accountTargets: NotificationAccountTargetRepository,
    private val crewTargets: NotificationCrewTargetRepository,
    private val accounts: AccountRepository,
    private val memberships: CrewMembershipRepository,
    private val clock: Clock,
    private val push: PushOutbox
) {
    @EventListener
    @Transactional
    fun crewApplicationResolved(event: CrewApplicationResolved) {
        val message = messages.save(NotificationMessage(
            type = if (event.approved) "CREW_APPLICATION_APPROVED" else "CREW_APPLICATION_REJECTED",
            senderType = NotificationSenderType.SYSTEM,
            title = if (event.approved) "크루 가입이 승인됐어요" else "크루 가입 신청 결과를 확인해 주세요",
            body = if (event.approved) "${event.crewName}에서 함께할 준비가 끝났어요." else "${event.crewName} 가입 신청이 반려됐어요. 운영진에게 문의해 주세요.",
            actionUrl = "?view=onboarding", publishedAt = LocalDateTime.now(clock),
            channels = linkedSetOf(NotificationChannel.IN_APP)
        ))
        accountTargets.save(NotificationAccountTarget(message, requireAccount(event.accountId)))
        push.enqueueMemberAlert(message)
    }

    @Transactional(readOnly = true)
    fun feed(accountId: Long, limit: Int): Feed {
        var crewIds = memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .map { it.crew.id!! }
        if (crewIds.isEmpty()) {
            crewIds = listOf(-1L)
        }
        val visibleCrewIds = crewIds
        val visible = messages.findVisible(
            accountId,
            visibleCrewIds,
            LocalDateTime.now(clock),
            PageRequest.of(0, limit.coerceIn(1, 100))
        )
        val receiptMap = receipts.findAllByAccount_IdAndNotification_IdIn(
            accountId,
            visible.mapNotNull { it.id }
        ).associateBy { it.notification!!.id!! }

        val items = visible.map { n ->
            Item.from(n, receiptMap[n.id], audienceOf(n, accountId, visibleCrewIds))
        }
        return Feed(items, items.count { !it.read })
    }

    @Transactional
    fun markRead(accountId: Long, notificationId: Long) {
        val message = messages.findById(notificationId)
            .orElseThrow { ResourceNotFoundException("Notification not found") }
        if (!isVisible(accountId, message)) {
            throw ForbiddenException("Notification is not visible to this account")
        }
        val account = accounts.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        receipts.findByAccount_IdAndNotification_Id(accountId, notificationId)
            .ifPresentOrElse(
                { r -> r.markRead(LocalDateTime.now(clock)) },
                { receipts.save(NotificationReceipt(message, account, LocalDateTime.now(clock))) }
            )
    }

    @Transactional
    fun createGlobal(senderId: Long, command: CreateCommand): Item {
        val sender = requireAccount(senderId)
        if (!sender.isPlatformAdmin) {
            throw ForbiddenException("Platform administrator access is required")
        }
        val message = save(command, NotificationSenderType.DEVELOPER, sender)
        globalTargets.save(NotificationGlobalTarget(message))
        return Item.from(message, null, NotificationAudienceType.GLOBAL)
    }

    @Transactional
    fun createManager(senderId: Long, crewId: Long, command: ManagerCreateCommand): List<Item> {
        val sender = requireAccount(senderId)
        val manager = memberships.findAllByAccountIdAndStatus(senderId, CrewMembershipStatus.ACTIVE)
            .firstOrNull { it.crew.id == crewId && it.hasManagerAccess() }
            ?: throw ForbiddenException("Active crew manager access is required")

        if (command.audienceType == NotificationAudienceType.CREW) {
            val message = save(command.message, NotificationSenderType.MANAGER, sender)
            crewTargets.save(NotificationCrewTarget(message, manager.crew))
            return listOf(Item.from(message, null, NotificationAudienceType.CREW))
        }
        if (command.audienceType != NotificationAudienceType.ACCOUNT || command.accountIds.isNullOrEmpty()) {
            throw IllegalArgumentException("ACCOUNT notifications require at least one accountId")
        }
        val requested = LinkedHashSet(command.accountIds)
        val members = memberships.findAllByCrewIdAndAccountIdInAndStatus(crewId, requested, CrewMembershipStatus.ACTIVE)
            .map { it.account.id!! }
            .toSet()
        if (members != requested) {
            throw ForbiddenException("Every recipient must be an active member of the managed crew")
        }
        val message = save(command.message, NotificationSenderType.MANAGER, manager.account)
        return requested.map { id ->
            val account = accounts.getReferenceById(id)
            accountTargets.save(NotificationAccountTarget(message, account))
            Item.from(message, null, NotificationAudienceType.ACCOUNT)
        }
    }

    private fun save(c: CreateCommand, senderType: NotificationSenderType, sender: Account): NotificationMessage {
        val channels = if (c.channels == null) LinkedHashSet() else LinkedHashSet(c.channels)
        channels.add(NotificationChannel.IN_APP)
        val message = NotificationMessage(
            type = c.type,
            senderType = senderType,
            senderAccount = sender,
            title = c.title,
            body = c.body,
            actionUrl = c.actionUrl,
            publishedAt = c.publishedAt ?: LocalDateTime.now(clock),
            expiresAt = c.expiresAt,
            channels = channels
        )
        return messages.save(message).also { push.enqueue(it) }
    }

    private fun requireAccount(id: Long): Account {
        return accounts.findById(id).orElseThrow { ResourceNotFoundException("Account not found") }
    }

    private fun isVisible(accountId: Long, message: NotificationMessage): Boolean {
        val now = LocalDateTime.now(clock)
        if (message.publishedAt.isAfter(now) || (message.expiresAt != null && !message.expiresAt!!.isAfter(now))) {
            return false
        }
        val crewIds = memberships.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .map { it.crew.id!! }
        return globalTargets.existsById(message.id!!)
            || accountTargets.existsByNotification_IdAndAccount_Id(message.id!!, accountId)
            || (crewIds.isNotEmpty() && crewTargets.existsByNotification_IdAndCrew_IdIn(message.id!!, crewIds))
    }

    private fun audienceOf(message: NotificationMessage, accountId: Long, crewIds: List<Long>): NotificationAudienceType {
        if (globalTargets.existsById(message.id!!)) return NotificationAudienceType.GLOBAL
        if (accountTargets.existsByNotification_IdAndAccount_Id(message.id!!, accountId)) return NotificationAudienceType.ACCOUNT
        return NotificationAudienceType.CREW
    }

    data class CreateCommand(
        val type: String,
        val title: String,
        val body: String,
        val actionUrl: String? = null,
        val channels: Set<NotificationChannel>? = null,
        val publishedAt: LocalDateTime? = null,
        val expiresAt: LocalDateTime? = null
    )

    data class ManagerCreateCommand(
        val audienceType: NotificationAudienceType,
        val accountIds: List<Long>? = null,
        val message: CreateCommand
    )

    data class Feed(
        val items: List<Item>,
        val unreadCount: Int
    )

    data class Item(
        val id: Long?,
        val notificationCode: String?,
        val type: String,
        val audienceType: NotificationAudienceType,
        val senderType: NotificationSenderType,
        val title: String,
        val body: String,
        val actionUrl: String?,
        val channels: Set<NotificationChannel>,
        val publishedAt: LocalDateTime,
        val read: Boolean,
        val contextDate: java.time.LocalDate? = null
    ) {
        companion object {
            fun from(n: NotificationMessage, r: NotificationReceipt?, audienceType: NotificationAudienceType): Item {
                return Item(
                    id = n.id,
                    notificationCode = n.publicCode,
                    type = n.type,
                    audienceType = audienceType,
                    senderType = n.senderType,
                    title = n.title,
                    body = n.body,
                    actionUrl = n.actionUrl,
                    channels = n.channels,
                    publishedAt = n.publishedAt,
                    read = r != null && r.readAt != null,
                    contextDate = n.contextDate
                )
            }
        }
    }
}
