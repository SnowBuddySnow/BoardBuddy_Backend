package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Component
class PushSettings(
    @Value("\${boardbuddy.expo-push.enabled:false}") enabled: Boolean,
    @Value("\${boardbuddy.expo-push.access-token:}") val token: String
) {
    val active = enabled && token.isNotBlank()
}

/** A row is visible to another worker only after the message and all its targets commit. */
@Component
class PushOutbox(private val db: JdbcTemplate, private val settings: PushSettings) {
    /** Only selected transactional notices to members opt in automatically. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun enqueueMemberAlert(message: NotificationMessage) {
        if (!settings.active) return
        message.channels.add(NotificationChannel.MOBILE_PUSH)
        enqueue(message)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun enqueue(message: NotificationMessage) {
        if (!settings.active || NotificationChannel.MOBILE_PUSH !in message.channels) return
        db.update(
            "INSERT INTO notification_push_outbox (notification_id, due_at) VALUES (?, ?)",
            message.id, message.publishedAt
        )
    }

    @Transactional
    fun expandNext(now: LocalDateTime): Boolean {
        val message = db.queryForList(
            """SELECT notification_id FROM notification_push_outbox WHERE due_at <= ?
               ORDER BY due_at LIMIT 1 FOR UPDATE SKIP LOCKED""",
            Long::class.java, now
        ).firstOrNull() ?: return false

        db.update(
            """INSERT INTO notification_push_deliveries
                    (notification_id, device_id, account_id, registered_at, due_at)
               SELECT n.id, d.id, d.account_id, d.registered_at, ?
               FROM notification_messages n CROSS JOIN notification_devices d
               WHERE n.id = ? AND $ELIGIBLE""",
            now, message, now, now, now.minusHours(1)
        )
        db.update("DELETE FROM notification_push_outbox WHERE notification_id = ?", message)
        return true
    }

    // Check authorization again before each send. Receipts never trigger another send.
    private companion object {
        const val ELIGIBLE = """
            n.published_at <= ? AND (n.expires_at IS NULL OR n.expires_at > ?) AND n.published_at > ?
            AND d.provider = 'EXPO'
            AND EXISTS (SELECT 1 FROM accounts a WHERE a.id = d.account_id AND a.status = 'ACTIVE')
            AND EXISTS (SELECT 1 FROM notification_message_channels ch
                        WHERE ch.notification_id = n.id AND ch.channel = 'MOBILE_PUSH')
            AND NOT EXISTS (SELECT 1 FROM notification_receipts r
                            WHERE r.notification_id = n.id AND r.account_id = d.account_id
                            AND (r.read_at IS NOT NULL OR r.dismissed_at IS NOT NULL))
            AND (EXISTS (SELECT 1 FROM notification_global_targets g WHERE g.notification_id = n.id)
              OR EXISTS (SELECT 1 FROM notification_account_targets t
                         WHERE t.notification_id = n.id AND t.account_id = d.account_id)
              OR EXISTS (SELECT 1 FROM notification_crew_targets c
                         JOIN crew_memberships m ON c.crew_id = m.crew_id
                         WHERE c.notification_id = n.id AND m.account_id = d.account_id AND m.status = 'ACTIVE'))
        """
    }

    class Claim(val message: Long, val device: Long, val attempt: Int, val ticket: String?)

    /** Persist the attempt before doing I/O. An interrupted worker releases its lease after a minute. */
    @Transactional
    fun claim(now: LocalDateTime): Claim? {
        val claim = db.query(
            """SELECT notification_id, device_id, attempts, ticket_id
               FROM notification_push_deliveries WHERE due_at <= ?
               ORDER BY due_at LIMIT 1 FOR UPDATE SKIP LOCKED""",
            { rs, _ -> Claim(rs.getLong(1), rs.getLong(2), rs.getInt(3) + 1, rs.getString(4)) }, now
        ).firstOrNull() ?: return null
        db.update(
            """UPDATE notification_push_deliveries SET due_at = ?, attempts = ?
               WHERE notification_id = ? AND device_id = ?""",
            now.plusMinutes(1), claim.attempt, claim.message, claim.device
        )
        return claim
    }

    fun tokenFor(claim: Claim, now: LocalDateTime): String? = db.queryForList(
        """SELECT d.push_token FROM notification_push_deliveries p
           JOIN notification_devices d ON p.device_id = d.id AND p.account_id = d.account_id
                                       AND p.registered_at = d.registered_at
           JOIN notification_messages n ON p.notification_id = n.id
           WHERE p.notification_id = ? AND p.device_id = ? AND p.attempts = ?
             AND p.ticket_id IS NULL AND $ELIGIBLE""",
        String::class.java, claim.message, claim.device, claim.attempt, now, now, now.minusHours(1)
    ).firstOrNull()

    /** Compare both phase and attempt so an old worker cannot complete another worker's lease. */
    @Transactional
    fun complete(claim: Claim, outcome: PushResult, now: LocalDateTime) {
        val match = "notification_id = ? AND device_id = ? AND attempts = ? AND ticket_id <=> ?"
        val params = arrayOf<Any?>(claim.message, claim.device, claim.attempt, claim.ticket)
        when {
            outcome is PushResult.Accepted -> db.update(
                """UPDATE notification_push_deliveries SET ticket_id = ?, attempts = 0, due_at = ?
                   WHERE $match""", outcome.ticket, now.plusMinutes(15), *params
            )
            outcome == PushResult.Retry && claim.attempt < MAX_ATTEMPTS -> db.update(
                "UPDATE notification_push_deliveries SET due_at = ? WHERE $match",
                now.plusMinutes(if (claim.attempt == 1) 1 else 5), *params
            )
            else -> {
                if (outcome == PushResult.Unregistered) {
                    db.update(
                        """DELETE d FROM notification_devices d
                           JOIN notification_push_deliveries p ON p.device_id = d.id
                               AND p.account_id = d.account_id AND p.registered_at = d.registered_at
                           WHERE d.provider = 'EXPO' AND $match""", *params
                    )
                }
                db.update("DELETE FROM notification_push_deliveries WHERE $match", *params)
            }
        }
    }
}

const val MAX_ATTEMPTS = 3
