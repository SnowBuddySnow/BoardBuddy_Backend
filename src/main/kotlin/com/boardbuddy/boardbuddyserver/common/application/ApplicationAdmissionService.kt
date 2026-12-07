package com.boardbuddy.boardbuddyserver.common.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.sql.Statement
import java.sql.Types
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ThreadLocalRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@ConfigurationProperties(prefix = "boardbuddy.admission")
class ApplicationAdmissionProperties(
    /** Applicants inside the room at once, per queue. */
    var concurrent: Int = 50,
    /** How long one admission (and its ticket) lasts. Polling does not extend it. */
    var lease: Duration = Duration.ofMinutes(10),
    /** A waiting applicant who stops polling for this long loses their place. */
    var waitingIdle: Duration = Duration.ofMinutes(2),
    /** How early applicants can wait before applications open. */
    var preOpen: Duration = Duration.ofMinutes(30)
)

@Configuration
@EnableConfigurationProperties(ApplicationAdmissionProperties::class)
class ApplicationAdmissionConfiguration

/**
 * A waiting room in front of application bursts. It only meters throughput: event capacity
 * checks and reservation-day serialization still decide every outcome, and no seat is held here.
 *
 * - While fewer than [ApplicationAdmissionProperties.concurrent] applicants are inside and nobody
 *   waits, a JOIN is admitted at once. Otherwise applicants queue and are admitted in batches.
 * - Admission returns a signed ticket (scope, principal, expiry). Application endpoints verify the
 *   ticket without touching the database.
 * - Polls write only the caller's own row. The batch admitter locks the queue row with SKIP LOCKED,
 *   so no poll ever waits for another poll.
 * - Arrivals before opening get a secret-keyed random order, so their order is shuffled at the
 *   opening instant and nobody gains by arriving earlier or rejoining.
 */
@Service
class ApplicationAdmissionService(
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
    private val properties: ApplicationAdmissionProperties,
    auth: FoundationAuthProperties
) {
    enum class Action { JOIN, STATUS, LEAVE }

    data class View(
        val status: String,
        val sequence: Long?,
        /** One-based place among waiting applicants. Null before opening and once admitted. */
        val position: Long?,
        /** When the admission and its ticket end (epoch milliseconds). */
        val expiresAt: Long?,
        val pollAfterMs: Long = 2000,
        /** Send as the X-Admission-Ticket header with application requests. */
        val ticket: String? = null,
        /** When applications open, for applicants waiting before opening (epoch milliseconds). */
        val opensAt: Long? = null
    )

    private data class Entry(
        val id: Long,
        val queueOrder: Long,
        val opensAt: Long?,
        val status: String,
        val leaseUntil: Long?,
        val lastSeen: Long
    )

    // Derived from the JWT secret with domain separation, like the event guest phone hashes.
    private val ticketKey = hmac(checkNotNull(auth.jwt.secret).toByteArray(), "application-admission-ticket:v1")
    private val orderKey = hmac(checkNotNull(auth.jwt.secret).toByteArray(), "application-admission-order:v1")

    /**
     * [opensAt] is the epoch millisecond when applications open, or null when they are open now.
     * Callers check eligibility first; this only manages the caller's place.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun update(scope: String, principal: String, action: Action, opensAt: Long? = null): View {
        val now = clock.millis()
        val pending = opensAt?.takeIf { it > now }
        if (action == Action.JOIN && pending != null && pending - now > properties.preOpen.toMillis()) {
            throw IllegalStateException("The waiting room opens ${properties.preOpen.toMinutes()} minutes before applications open")
        }
        ensureScope(scope)
        var entry = find(scope, principal)
        if (action == Action.LEAVE) {
            if (entry != null && entry.status in LIVE) {
                jdbc.update("UPDATE application_admission_entries SET status='LEFT', lease_until=NULL, last_seen=? WHERE id=?", now, entry.id)
                if (entry.status == "ADMITTED") tryAdvance(scope, now)
            }
            return View("LEFT", entry?.id, null, null)
        }
        if (action == Action.JOIN && (entry == null || !isLive(entry, now))) {
            entry = enqueue(scope, principal, pending, now)
        }
        if (entry == null) return View("NONE", null, null, null)
        if (entry.status == "WAITING" && isLive(entry, now) && now - entry.lastSeen >= HEARTBEAT_WRITE_MS) {
            jdbc.update("UPDATE application_admission_entries SET last_seen=? WHERE id=? AND status='WAITING'", now, entry.id)
        }
        var roomHadSpace = false
        if (entry.status == "WAITING" && isLive(entry, now) && eligible(entry, now) && admittedCount(scope, now) < properties.concurrent) {
            roomHadSpace = true
            tryAdvance(scope, now)
            entry = find(scope, principal) ?: return View("NONE", null, null, null)
        }
        return view(scope, principal, entry, now, roomHadSpace)
    }

    /**
     * Application endpoints call this before any write. A valid ticket passes without a database
     * read. Without a ticket, only an idle room lets the request through, which keeps older
     * clients working outside bursts while nobody can overtake people who are waiting.
     */
    fun requireTicket(scope: String, principal: String, ticket: String?) {
        val now = clock.millis()
        if (ticket != null) {
            if (verify(ticket, scope, principal, now)) return
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Your waiting-room turn has ended; join the queue again")
        }
        val waiting = jdbc.queryForObject(
            "SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status='WAITING' AND last_seen>?",
            Long::class.java, scope, now - properties.waitingIdle.toMillis())!!
        if (waiting == 0L && admittedCount(scope, now) < properties.concurrent) return
        throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Application queue: wait for your turn")
    }

    private fun view(scope: String, principal: String, entry: Entry, now: Long, roomHadSpace: Boolean): View {
        val status = if (entry.status in LIVE && !isLive(entry, now)) "EXPIRED" else entry.status
        return when (status) {
            "ADMITTED" -> View("ADMITTED", entry.id, null, entry.leaseUntil, ADMITTED_POLL_MS,
                issue(scope, principal, entry.leaseUntil!!))
            "WAITING" -> if (!eligible(entry, now)) {
                val remaining = entry.opensAt!! - now
                // Spread the first post-opening polls; the order is already fixed by then.
                val poll = if (remaining > PRE_OPEN_POLL_MS) PRE_OPEN_POLL_MS else remaining + ThreadLocalRandom.current().nextLong(0, 1500)
                View("WAITING", entry.id, null, null, poll, opensAt = entry.opensAt)
            } else {
                val ahead = jdbc.queryForObject(
                    """SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status='WAITING'
                        AND queue_order<? AND last_seen>? AND (opens_at IS NULL OR opens_at<=?)""",
                    Long::class.java, scope, entry.queueOrder, now - properties.waitingIdle.toMillis(), now)!!
                val position = ahead + 1
                View("WAITING", entry.id, position, null, if (roomHadSpace) 500L else pollAfter(position, properties.concurrent))
            }
            else -> View(status, entry.id, null, null)
        }
    }

    /**
     * New places are created one at a time per queue. Only first joins and rejoins take this lock;
     * retries and polls of a live place never do. Serializing here also keeps concurrent first
     * joins of one principal from colliding on the unique key.
     */
    private fun enqueue(scope: String, principal: String, pending: Long?, now: Long): Entry? {
        jdbc.queryForList("SELECT scope_key FROM application_admission_scopes WHERE scope_key=? FOR UPDATE", String::class.java, scope)
        val current = find(scope, principal)
        if (current != null && isLive(current, now)) return current
        // Rejoining after expiry or leaving goes to the tail with a new sequence.
        if (current != null) jdbc.update("DELETE FROM application_admission_entries WHERE id=?", current.id)
        val preOpenOrder = pending?.let { preOpenOrder(scope, principal, it) }
        val keys = GeneratedKeyHolder()
        jdbc.update({ connection ->
            connection.prepareStatement(
                """INSERT INTO application_admission_entries(scope_key,principal_key,queue_order,opens_at,status,last_seen)
                    VALUES (?,?,?,?,'WAITING',?)""", Statement.RETURN_GENERATED_KEYS
            ).apply {
                setString(1, scope)
                setString(2, principal)
                setLong(3, preOpenOrder ?: Long.MAX_VALUE)
                if (pending == null) setNull(4, Types.BIGINT) else setLong(4, pending)
                setLong(5, now)
            }
        }, keys)
        val id = keys.key!!.toLong()
        val order = preOpenOrder ?: (OPEN_BASE + id)
        if (preOpenOrder == null) jdbc.update("UPDATE application_admission_entries SET queue_order=? WHERE id=?", order, id)
        return Entry(id, order, pending, "WAITING", null, now)
    }

    /** Admits waiting applicants into every free place. Only one caller per queue runs it at a time. */
    private fun tryAdvance(scope: String, now: Long) {
        val locked = jdbc.queryForList(
            "SELECT scope_key FROM application_admission_scopes WHERE scope_key=? FOR UPDATE SKIP LOCKED", String::class.java, admitKey(scope))
        if (locked.isEmpty()) return
        jdbc.update("UPDATE application_admission_entries SET status='EXPIRED', lease_until=NULL WHERE scope_key=? AND status='ADMITTED' AND lease_until<=?",
            scope, now)
        jdbc.update("UPDATE application_admission_entries SET status='EXPIRED' WHERE scope_key=? AND status='WAITING' AND last_seen<=?",
            scope, now - properties.waitingIdle.toMillis())
        val free = properties.concurrent - admittedCount(scope, now)
        if (free > 0) {
            jdbc.update("""UPDATE application_admission_entries SET status='ADMITTED', lease_until=?
                WHERE scope_key=? AND status='WAITING' AND (opens_at IS NULL OR opens_at<=?)
                ORDER BY queue_order LIMIT $free""", now + properties.lease.toMillis(), scope, now)
        }
        jdbc.update("DELETE FROM application_admission_entries WHERE scope_key=? AND status IN ('LEFT','EXPIRED','COMPLETED') AND last_seen<? LIMIT 500",
            scope, now - RETENTION_MS)
    }

    private fun admittedCount(scope: String, now: Long): Long = jdbc.queryForObject(
        "SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status='ADMITTED' AND lease_until>?",
        Long::class.java, scope, now)!!

    /** Each queue has an enqueue row and a separate admit row, so joins never stall batch admission. */
    private fun ensureScope(scope: String) {
        // A plain read in the common case. Only a brand-new queue writes, and it takes the exclusive
        // lock up front: a duplicate-key shared lock followed by FOR UPDATE would deadlock in a burst.
        val keys = listOf(scope, admitKey(scope))
        val present = jdbc.queryForList("SELECT scope_key FROM application_admission_scopes WHERE scope_key IN (?,?)",
            String::class.java, *keys.toTypedArray()).toSet()
        keys.filter { it !in present }.forEach { key ->
            jdbc.update("INSERT INTO application_admission_scopes(scope_key) VALUES (?) ON DUPLICATE KEY UPDATE scope_key=scope_key", key)
        }
    }

    private fun admitKey(scope: String) = "$scope#admit"

    private fun find(scope: String, principal: String): Entry? = jdbc.query(
        "SELECT id,queue_order,opens_at,status,lease_until,last_seen FROM application_admission_entries WHERE scope_key=? AND principal_key=?",
        { rs, _ ->
            Entry(rs.getLong(1), rs.getLong(2), rs.getObject(3)?.let { (it as Number).toLong() }, rs.getString(4),
                rs.getObject(5)?.let { (it as Number).toLong() }, rs.getLong(6))
        },
        scope, principal
    ).firstOrNull()

    private fun isLive(entry: Entry, now: Long) = when (entry.status) {
        "WAITING" -> entry.lastSeen > now - properties.waitingIdle.toMillis()
        "ADMITTED" -> entry.leaseUntil != null && entry.leaseUntil > now
        else -> false
    }

    private fun eligible(entry: Entry, now: Long) = entry.opensAt == null || entry.opensAt <= now

    /** Stable per opening, so rejoining before opening cannot reroll the order. */
    private fun preOpenOrder(scope: String, principal: String, opensAt: Long): Long {
        val digest = hmac(orderKey, "$scope\u0000$opensAt\u0000$principal")
        return ByteBuffer.wrap(digest).long ushr 24
    }

    private fun issue(scope: String, principal: String, expiresAt: Long): String {
        val payload = "$scope\u0000$principal\u0000$expiresAt".toByteArray()
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return "v1.${encoder.encodeToString(payload)}.${encoder.encodeToString(hmac(ticketKey, payload))}"
    }

    private fun verify(ticket: String, scope: String, principal: String, now: Long): Boolean {
        if (ticket.length > MAX_TICKET_LENGTH) return false
        val parts = ticket.split('.')
        if (parts.size != 3 || parts[0] != "v1") return false
        val decoder = Base64.getUrlDecoder()
        val payload = runCatching { decoder.decode(parts[1]) }.getOrNull() ?: return false
        val signature = runCatching { decoder.decode(parts[2]) }.getOrNull() ?: return false
        if (!MessageDigest.isEqual(signature, hmac(ticketKey, payload))) return false
        val fields = String(payload).split('\u0000')
        if (fields.size != 3 || fields[0] != scope || fields[1] != principal) return false
        val expiresAt = fields[2].toLongOrNull() ?: return false
        return expiresAt > now
    }

    companion object {
        val LIVE = setOf("WAITING", "ADMITTED")
        /** Orders at or above this belong to arrivals after opening, in arrival order. */
        const val OPEN_BASE = 1L shl 40
        const val HEARTBEAT_WRITE_MS = 15_000L
        const val PRE_OPEN_POLL_MS = 15_000L
        const val ADMITTED_POLL_MS = 30_000L
        const val RETENTION_MS = 86_400_000L
        const val MAX_TICKET_LENGTH = 512
        const val TICKET_HEADER = "X-Admission-Ticket"

        /** Near the front polls often; far back polls rarely so a burst does not become a poll storm. */
        fun pollAfter(position: Long, concurrent: Int): Long = when {
            position <= concurrent -> 1000L
            position <= concurrent * 5L -> 3000L
            else -> 5000L
        }

        fun eventScope(id: Long) = "EVENT:$id"
        /** One queue per season house. An admitted applicant can book several dates. */
        fun houseScope(id: Long) = "HOUSE:$id"
        fun accountPrincipal(id: Long) = "ACCOUNT:$id"
        /** Guest bookings queue under the member who books them. */
        fun reservationPrincipal(id: Long) = accountPrincipal(id)
        fun phonePrincipal(fingerprint: String) = "PHONE:$fingerprint"

        private fun hmac(key: ByteArray, value: String) = hmac(key, value.toByteArray())
        private fun hmac(key: ByteArray, value: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(value)
    }
}
