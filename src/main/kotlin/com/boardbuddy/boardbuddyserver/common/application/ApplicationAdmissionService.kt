package com.boardbuddy.boardbuddyserver.common.application

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Clock

/**
 * One database-serialized processing lease per resource. No seat is allocated here.
 * All nodes share the same ordering; the mutation holds this lock until its own commit.
 */
@Service
class ApplicationAdmissionService(private val jdbc: JdbcTemplate, private val clock: Clock) {
    enum class Action { JOIN, STATUS, LEAVE }
    data class View(
        val status: String,
        val sequence: Long?,
        val position: Long?,
        val expiresAt: Long?,
        val pollAfterMs: Long = 2000
    )
    private data class Entry(val principal: String, val sequence: Long, val status: String, val lease: Long?)

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun update(scope: String, principal: String, action: Action): View {
        lock(scope)
        val now = clock.millis()
        expire(scope, now)
        var entry = find(scope, principal)
        if (action == Action.LEAVE) {
            jdbc.update("UPDATE application_admission_entries SET status='LEFT', lease_until=NULL, last_seen=? WHERE scope_key=? AND principal_key=?", now, scope, principal)
            advance(scope, now)
            return View("LEFT", entry?.sequence, null, null)
        }
        if (action == Action.JOIN && (entry == null || entry.status !in LIVE)) {
            entry = insert(scope, principal, now)
        }
        if (entry?.status in LIVE) {
            jdbc.update("UPDATE application_admission_entries SET last_seen=? WHERE scope_key=? AND principal_key=?", now, scope, principal)
        }
        advance(scope, now)
        entry = find(scope, principal) ?: return View("NONE", null, null, null)
        val position = if (entry.status in LIVE) jdbc.queryForObject(
            "SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status IN ('WAITING','ADMITTED') AND sequence_number<=?",
            Long::class.java, scope, entry.sequence
        ) else null
        return View(entry.status, entry.sequence, position, entry.lease, pollAfter(entry.status, position))
    }

    /**
     * Legacy callers may enter an idle queue automatically, but cannot overtake queued users.
     * Completion rolls back with the application if any business validation fails.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun requireTurn(scope: String, principal: String) {
        val view = update(scope, principal, Action.JOIN)
        if (view.status != "ADMITTED") {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Application queue: wait for your turn")
        }
        jdbc.update("UPDATE application_admission_entries SET status='COMPLETED', lease_until=NULL WHERE scope_key=? AND principal_key=?", scope, principal)
        // Hand the turn over in the same commit so the next applicant does not wait for a poll.
        advance(scope, clock.millis())
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun completeExisting(scope: String, principal: String) {
        lock(scope)
        jdbc.update("UPDATE application_admission_entries SET status='COMPLETED', lease_until=NULL WHERE scope_key=? AND principal_key=? AND status IN ('WAITING','ADMITTED')", scope, principal)
        advance(scope, clock.millis())
    }

    private fun lock(scope: String) {
        // INSERT IGNORE would take a shared duplicate-key lock then deadlock on
        // the FOR UPDATE upgrade when many pollers arrive together.
        jdbc.update("INSERT INTO application_admission_scopes(scope_key) VALUES (?) ON DUPLICATE KEY UPDATE last_sequence=last_sequence", scope)
        jdbc.queryForObject("SELECT last_sequence FROM application_admission_scopes WHERE scope_key=? FOR UPDATE", Long::class.java, scope)
    }

    private fun expire(scope: String, now: Long) {
        jdbc.update("""UPDATE application_admission_entries SET status='EXPIRED', lease_until=NULL
            WHERE scope_key=? AND ((status='ADMITTED' AND lease_until<=?) OR (status='WAITING' AND last_seen<=?))""",
            scope, now, now - WAITING_IDLE_MS)
        jdbc.update("DELETE FROM application_admission_entries WHERE scope_key=? AND status NOT IN ('WAITING','ADMITTED') AND last_seen<?",
            scope, now - RETENTION_MS)
    }

    private fun advance(scope: String, now: Long) {
        val active = jdbc.queryForObject("SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status='ADMITTED'", Long::class.java, scope)!!
        if (active > 0) return
        jdbc.update("""UPDATE application_admission_entries SET status='ADMITTED', lease_until=?
            WHERE scope_key=? AND status='WAITING' ORDER BY sequence_number LIMIT 1""", now + LEASE_MS, scope)
    }

    private fun insert(scope: String, principal: String, now: Long): Entry {
        jdbc.update("UPDATE application_admission_scopes SET last_sequence=last_sequence+1 WHERE scope_key=?", scope)
        val sequence = jdbc.queryForObject("SELECT last_sequence FROM application_admission_scopes WHERE scope_key=?", Long::class.java, scope)!!
        jdbc.update("""INSERT INTO application_admission_entries(scope_key,principal_key,sequence_number,status,last_seen)
            VALUES (?,?,?,'WAITING',?) ON DUPLICATE KEY UPDATE sequence_number=?,status='WAITING',lease_until=NULL,last_seen=?""",
            scope, principal, sequence, now, sequence, now)
        return Entry(principal, sequence, "WAITING", null)
    }

    private fun find(scope: String, principal: String): Entry? = jdbc.query(
        "SELECT principal_key,sequence_number,status,lease_until FROM application_admission_entries WHERE scope_key=? AND principal_key=?",
        { rs, _ -> Entry(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getObject(4)?.let { (it as Number).toLong() }) },
        scope, principal
    ).firstOrNull()

    companion object {
        val LIVE = setOf("WAITING", "ADMITTED")
        /** The next applicants poll faster so a single lease turns over in well under a second. */
        fun pollAfter(status: String, position: Long?): Long = when {
            status == "WAITING" && position != null && position <= 2 -> 500L
            status == "WAITING" && position != null && position <= 5 -> 1000L
            else -> 2000L
        }
        const val LEASE_MS = 30_000L
        const val WAITING_IDLE_MS = 120_000L
        const val RETENTION_MS = 86_400_000L
        fun eventScope(id: Long) = "EVENT:$id"
        fun houseScope(id: Long, date: java.time.LocalDate) = "HOUSE:$id:$date"
        fun accountPrincipal(id: Long) = "ACCOUNT:$id"
        fun reservationPrincipal(id: Long) = accountPrincipal(id)
    }
}
