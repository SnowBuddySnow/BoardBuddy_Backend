package com.boardbuddy.boardbuddyserver.developer.infrastructure

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Aggregate reads for daily monitoring. Personal names, contact details, student numbers, public user codes
 * and free-text reasons must never be selected here: MONITOR_READ grants may live for months.
 */
@Repository
class DeveloperMonitoringStore(private val jdbc: JdbcTemplate) {
    fun reservationChanges(since: LocalDateTime): ReservationChanges = jdbc.queryForObject("""
        SELECT (SELECT COUNT(*) FROM reservations WHERE created_at >= ?) created,
               (SELECT COUNT(*) FROM reservations WHERE canceled_at >= ?) canceled
        """, { rs, _ -> ReservationChanges(rs.getLong("created"), rs.getLong("canceled")) }, since, since)!!

    fun activeHouses(): List<HouseRow> = jdbc.query("""
        SELECT id, name, daily_capacity, capacity_limited, open_day_of_week, open_time_kst, open_offset_days,
               booking_window_days, cancel_cutoff_mode, cancel_cutoff_day_of_week, cancel_cutoff_day_offset,
               cancel_cutoff_time_kst, version, updated_by_account_id, updated_at
        FROM season_houses WHERE is_active = 1 ORDER BY id
        """, { rs, _ -> HouseRow(rs.getLong("id"), rs.getString("name"), rs.getInt("daily_capacity"),
            rs.getBoolean("capacity_limited"),
            HouseSettings(rs.getString("open_day_of_week"), rs.time("open_time_kst"), rs.getInt("open_offset_days"),
                rs.getInt("booking_window_days"), rs.getString("cancel_cutoff_mode"), rs.getString("cancel_cutoff_day_of_week"),
                rs.getInt("cancel_cutoff_day_offset"), rs.time("cancel_cutoff_time_kst")!!),
            rs.getLong("version"), rs.getLong("updated_by_account_id").takeUnless { rs.wasNull() }, rs.dateTime("updated_at")!!) })

    fun upcomingDays(today: LocalDate): List<DayRow> = jdbc.query("""
        SELECT d.season_house_id, d.reservation_date, SUM(r.status = 'CONFIRMED') confirmed,
               SUM(r.status = 'CONFIRMED' AND r.quota_overridden = 1) overridden,
               SUM(r.status = 'WAITING') waiting,
               SUM(r.status = 'WAITING' AND r.waitlist_reason = 'HOUSE_FULL') waiting_house_full
        FROM reservations r JOIN reservation_days d ON d.id = r.reservation_day_id
        WHERE r.status IN ('CONFIRMED', 'WAITING') AND d.reservation_date >= ?
        GROUP BY d.season_house_id, d.reservation_date ORDER BY d.season_house_id, d.reservation_date
        """, { rs, _ -> DayRow(rs.getLong("season_house_id"), rs.getObject("reservation_date", LocalDate::class.java),
            rs.getInt("confirmed"), rs.getInt("overridden"), rs.getInt("waiting"), rs.getInt("waiting_house_full")) }, today)

    fun upcomingBookingsByCrew(today: LocalDate, since: LocalDateTime): List<CrewBookingRow> = jdbc.query("""
        SELECT d.season_house_id, c.id crew_id, c.name crew_name, COUNT(*) nights,
               COUNT(DISTINCT r.participant_account_id) + COUNT(DISTINCT r.guest_id) people,
               MIN(d.reservation_date) first_stay, MAX(d.reservation_date) last_stay, SUM(r.created_at >= ?) new_nights
        FROM reservations r JOIN reservation_days d ON d.id = r.reservation_day_id JOIN crews c ON c.id = r.booking_crew_id
        WHERE r.status = 'CONFIRMED' AND d.reservation_date >= ?
        GROUP BY d.season_house_id, c.id, c.name ORDER BY d.season_house_id, nights DESC, c.id
        """, { rs, _ -> CrewBookingRow(rs.getLong("season_house_id"), rs.getLong("crew_id"), rs.getString("crew_name"),
            rs.getInt("nights"), rs.getInt("people"), rs.getObject("first_stay", LocalDate::class.java),
            rs.getObject("last_stay", LocalDate::class.java), rs.getInt("new_nights")) }, since, today)

    fun crews(since: LocalDateTime): List<CrewStatusRow> = jdbc.query("""
        SELECT c.id, c.name, COALESCE(m.members, 0) members, COALESCE(m.new_members, 0) new_members,
               COALESCE(a.pending, 0) pending, a.oldest_pending
        FROM crews c
        LEFT JOIN (SELECT crew_id, COUNT(*) members, SUM(joined_at >= ?) new_members
                   FROM crew_memberships WHERE status = 'ACTIVE' GROUP BY crew_id) m ON m.crew_id = c.id
        LEFT JOIN (SELECT crew_id, COUNT(*) pending, MIN(created_at) oldest_pending
                   FROM membership_applications WHERE status = 'PENDING' GROUP BY crew_id) a ON a.crew_id = c.id
        WHERE c.status = 'ACTIVE' AND c.approval_status = 'APPROVED' ORDER BY members DESC, c.id
        """, { rs, _ -> CrewStatusRow(rs.getLong("id"), rs.getString("name"), rs.getInt("members"), rs.getInt("new_members"),
            rs.getInt("pending"), rs.dateTime("oldest_pending")) }, since)

    fun crewsAwaitingApproval(): List<PendingCrewRow> = jdbc.query("""
        SELECT id, name, created_at FROM crews WHERE approval_status = 'PENDING' ORDER BY id
        """, { rs, _ -> PendingCrewRow(rs.getLong("id"), rs.getString("name"), rs.dateTime("created_at")!!) })

    /** Changes only: audited reads, including this summary's own, would drown them out. */
    fun developerChanges(since: LocalDateTime): List<DeveloperChangeRow> = jdbc.query("""
        SELECT developer_account_id, operation, COUNT(*) total, MAX(created_at) last_at
        FROM developer_operation_audits
        WHERE created_at >= ? AND (before_state IS NOT NULL OR after_state IS NOT NULL)
        GROUP BY developer_account_id, operation ORDER BY last_at DESC, developer_account_id, operation
        """, { rs, _ -> DeveloperChangeRow(rs.getLong("developer_account_id"), rs.getString("operation"),
            rs.getInt("total"), rs.dateTime("last_at")!!) }, since)

    fun managerActions(since: LocalDateTime): List<ManagerActionRow> = jdbc.query("""
        SELECT season_house_id, manager_account_id, action_type, COUNT(*) total FROM manager_action_logs
        WHERE created_at >= ? GROUP BY season_house_id, manager_account_id, action_type
        ORDER BY season_house_id, manager_account_id, action_type
        """, { rs, _ -> ManagerActionRow(rs.getLong("season_house_id").takeUnless { rs.wasNull() },
            rs.getLong("manager_account_id"), rs.getString("action_type"), rs.getInt("total")) }, since)

    private fun ResultSet.dateTime(column: String): LocalDateTime? = getObject(column, LocalDateTime::class.java)
    private fun ResultSet.time(column: String): LocalTime? = getObject(column, LocalTime::class.java)

    data class ReservationChanges(val created: Long, val canceled: Long)
    data class HouseSettings(val openDayOfWeek: String?, val openTime: LocalTime?, val openOffsetDays: Int,
        val bookingWindowDays: Int, val cancelCutoffMode: String, val cancelCutoffDayOfWeek: String,
        val cancelCutoffDayOffset: Int, val cancelCutoffTime: LocalTime)
    data class HouseRow(val id: Long, val name: String, val dailyCapacity: Int, val capacityLimited: Boolean,
        val settings: HouseSettings, val version: Long, val updatedByAccountId: Long?, val updatedAt: LocalDateTime)
    data class DayRow(val houseId: Long, val date: LocalDate, val confirmed: Int, val overridden: Int, val waiting: Int,
        val waitingHouseFull: Int)
    data class CrewBookingRow(val houseId: Long, val crewId: Long, val crewName: String, val nights: Int, val people: Int,
        val firstStay: LocalDate, val lastStay: LocalDate, val newNights: Int)
    data class CrewStatusRow(val crewId: Long, val name: String, val members: Int, val newMembers: Int,
        val pendingApplications: Int, val oldestPendingAt: LocalDateTime?)
    data class PendingCrewRow(val crewId: Long, val name: String, val createdAt: LocalDateTime)
    data class DeveloperChangeRow(val developerAccountId: Long, val operation: String, val count: Int, val lastAt: LocalDateTime)
    data class ManagerActionRow(val seasonHouseId: Long?, val managerAccountId: Long, val actionType: String, val count: Int)
}
