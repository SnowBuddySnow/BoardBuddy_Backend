package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Clock
import java.time.LocalDateTime

/**
 * Enforces published privacy-policy retention and de-identification limits:
 * - Verification challenges & expired tokens: deleted 7 days after creation/expiry.
 * - Unconverted non-member event profiles: redacted 30 days after the latest event ends.
 * - Non-member originals that converted into an account (conversion only links them, so the original
 *   name, phone, memo and consent text stay): redacted 1 year after that account withdrew.
 * - Deleted accounts' residual settlement/audit free-text PII: scrubbed 1 year after withdrawal,
 *   including unsubmitted consent drafts.
 * - Season-house guests: name and phone number redacted 2 years after their last stay (or after
 *   registering, if they never stayed), with the free text on their stays and charges.
 * - Health, diet and emergency-contact answers given for an event: removed 30 days after that event
 *   ends, for members and non-members alike. Each event has its own clock, so joining another event
 *   does not keep an old answer, and an answer copied into an account by conversion goes too.
 */
@Service
class PrivacyRetentionService(
    private val jdbcTemplate: JdbcTemplate,
    private val clock: Clock
) {
    companion object {
        /** Season-house guests: decided 2026-12-10 (privacy policy 3항, Decision card). */
        const val GUEST_RETENTION_YEARS = 2L

        /** Health answers. A ticked box is itself the answer here ("I take medication"), so it goes too. */
        val HEALTH_ANSWER_CATEGORIES = listOf(
            ConsentCategory.MEDICATION_INFORMATION,
            ConsentCategory.DIETARY_ACCESSIBILITY
        )

        /**
         * Answers needed only to run the event safely. The text goes. A ticked box outside
         * [HEALTH_ANSWER_CATEGORIES] is a consent, not an answer, and stays as proof of it.
         */
        val EVENT_ONLY_ANSWER_CATEGORIES = HEALTH_ANSWER_CATEGORIES + listOf(
            ConsentCategory.SENSITIVE_INFORMATION,
            ConsentCategory.EMERGENCY_CONTACT
        )
    }

    data class RetentionSummary(
        val purgedVerificationChallenges: Int,
        val purgedExpiredTokens: Int,
        val redactedNonMemberProfiles: Int,
        val scrubbedDeletedAccountRecords: Int,
        val redactedSeasonHouseGuests: Int = 0,
        val purgedEventAnswers: Int = 0
    )

    @Transactional
    fun runRetentionPass(): RetentionSummary = runRetentionPass(LocalDateTime.now(clock))

    @Transactional
    fun runRetentionPass(now: LocalDateTime): RetentionSummary {
        val sevenDaysAgo = Timestamp.valueOf(now.minusDays(7))
        val thirtyDaysAgo = Timestamp.valueOf(now.minusDays(30))
        val oneYearAgo = Timestamp.valueOf(now.minusYears(1))
        val nowTs = Timestamp.valueOf(now)

        val purgedChallenges = purgeExpiredVerificationChallenges(sevenDaysAgo)
        val purgedTokens = purgeExpiredTokensAndSessions(sevenDaysAgo)
        val redactedNonMembers = redactExpiredNonMemberProfiles(nowTs, thirtyDaysAgo, oneYearAgo)
        val purgedAnswers = purgeEventOnlyAnswers(thirtyDaysAgo)
        val scrubbedDeleted = scrubDeletedAccountResidualPii(nowTs, oneYearAgo)
        val redactedGuests = redactExpiredSeasonHouseGuests(
            now.toLocalDate().minusYears(GUEST_RETENTION_YEARS),
            Timestamp.valueOf(now.minusYears(GUEST_RETENTION_YEARS))
        )

        jdbcTemplate.update("""
            DELETE h FROM manager_memo_revisions h
            LEFT JOIN crew_member_manager_notes n ON n.id=h.note_id
            LEFT JOIN reservations r ON r.id=h.reservation_id
            WHERE h.edited_at <= ? OR n.deleted_at IS NOT NULL
                OR (h.reservation_id IS NOT NULL AND r.manager_memo IS NULL)
        """.trimIndent(), thirtyDaysAgo)
        return RetentionSummary(
            purgedVerificationChallenges = purgedChallenges,
            purgedExpiredTokens = purgedTokens,
            redactedNonMemberProfiles = redactedNonMembers,
            scrubbedDeletedAccountRecords = scrubbedDeleted,
            redactedSeasonHouseGuests = redactedGuests,
            purgedEventAnswers = purgedAnswers
        )
    }

    private fun purgeEventOnlyAnswers(cutoff: Timestamp): Int {
        fun sqlList(categories: List<ConsentCategory>) = categories.joinToString(",") { "'${it.name}'" }
        val categories = sqlList(EVENT_ONLY_ANSWER_CATEGORIES)
        val health = sqlList(HEALTH_ANSWER_CATEGORIES)
        return listOf("event_participant_consents", "event_participant_consent_drafts", "event_non_member_consents").sumOf { table ->
            jdbcTemplate.update(
                """
                UPDATE $table c
                JOIN event_consent_items i ON i.id = c.consent_item_id
                JOIN events e ON e.id = i.event_id
                SET c.response_text = NULL,
                    c.agreed = CASE WHEN i.category IN ($health) THEN NULL ELSE c.agreed END
                WHERE i.category IN ($categories)
                  AND (c.response_text IS NOT NULL OR (c.agreed IS NOT NULL AND i.category IN ($health)))
                  AND COALESCE(e.ends_at, e.starts_at) < ?
                """.trimIndent(),
                cutoff
            )
        }
    }

    private fun purgeExpiredVerificationChallenges(cutoff: Timestamp): Int {
        var deleted = 0
        deleted += jdbcTemplate.update(
            "DELETE FROM phone_verification_challenges WHERE created_at < ?",
            cutoff
        )
        deleted += jdbcTemplate.update(
            "DELETE FROM school_email_verification_challenges WHERE created_at < ?",
            cutoff
        )
        deleted += jdbcTemplate.update(
            "DELETE FROM non_member_phone_challenges WHERE created_at < ?",
            cutoff
        )
        return deleted
    }

    private fun purgeExpiredTokensAndSessions(cutoff: Timestamp): Int {
        var deleted = 0
        deleted += jdbcTemplate.update(
            "DELETE FROM non_member_conversion_tokens WHERE expires_at < ?",
            cutoff
        )
        deleted += jdbcTemplate.update(
            "DELETE FROM refresh_tokens WHERE expires_at < ?",
            cutoff
        )
        deleted += jdbcTemplate.update(
            """
            DELETE FROM refresh_sessions
            WHERE revoked_at IS NOT NULL
              AND revoked_at < ?
              AND NOT EXISTS (
                  SELECT 1 FROM refresh_tokens rt WHERE rt.session_id = refresh_sessions.id
              )
            """.trimIndent(),
            cutoff
        )
        return deleted
    }

    private fun redactExpiredNonMemberProfiles(now: Timestamp, cutoff: Timestamp, withdrawnCutoff: Timestamp): Int {
        val unconvertedIds = jdbcTemplate.queryForList(
            """
            SELECT p.id
            FROM non_member_profiles p
            WHERE p.converted_account_id IS NULL
              AND p.redacted_at IS NULL
              AND (
                  (
                      EXISTS (
                          SELECT 1 FROM event_non_member_participants enmp
                          WHERE enmp.non_member_id = p.id
                      )
                      AND NOT EXISTS (
                          SELECT 1
                          FROM event_non_member_participants enmp
                          JOIN events e ON e.id = enmp.event_id
                          WHERE enmp.non_member_id = p.id
                            AND COALESCE(e.ends_at, e.starts_at) >= ?
                      )
                  )
                  OR (
                      NOT EXISTS (
                          SELECT 1 FROM event_non_member_participants enmp
                          WHERE enmp.non_member_id = p.id
                      )
                      AND p.created_at < ?
                  )
              )
            """.trimIndent(),
            Long::class.java,
            cutoff,
            cutoff
        )
        // Conversion keeps the original profile, participation and consent rows and only links the profile
        // to the new account, so they outlive the member unless the withdrawal clock covers them too.
        val convertedIds = jdbcTemplate.queryForList(
            """
            SELECT p.id
            FROM non_member_profiles p
            JOIN accounts a ON a.id = p.converted_account_id
            WHERE p.redacted_at IS NULL
              AND a.status = 'DELETED'
              AND a.updated_at < ?
            """.trimIndent(),
            Long::class.java,
            withdrawnCutoff
        )
        return redactNonMemberProfiles((unconvertedIds + convertedIds).distinct(), now)
    }

    private fun redactNonMemberProfiles(eligibleIds: List<Long>, now: Timestamp): Int {
        if (eligibleIds.isEmpty()) return 0

        val placeholders = eligibleIds.joinToString(",") { "?" }
        val idsArray = eligibleIds.toTypedArray<Any>()

        jdbcTemplate.update(
            """
            UPDATE event_non_member_consents c
            JOIN event_non_member_participants enmp ON enmp.id = c.event_non_member_participant_id
            SET c.response_text = NULL
            WHERE enmp.non_member_id IN ($placeholders)
              AND c.response_text IS NOT NULL
            """.trimIndent(),
            *idsArray
        )
        jdbcTemplate.update(
            """
            UPDATE event_non_member_participants
            SET manager_memo = NULL,
                declared_school_name = '비식별화',
                declared_crew_name = '비식별화'
            WHERE non_member_id IN ($placeholders)
            """.trimIndent(),
            *idsArray
        )
        return jdbcTemplate.update(
            """
            UPDATE non_member_profiles
            SET normalized_phone_number = NULL,
                phone_fingerprint = NULL,
                phone_last_digits = NULL,
                phone_verified_at = NULL,
                name = NULL,
                affiliated_school_id = NULL,
                affiliated_school_name = NULL,
                affiliated_crew_name = NULL,
                redacted_at = ?
            WHERE id IN ($placeholders)
            """.trimIndent(),
            now,
            *idsArray
        )
    }

    /**
     * Guests are not accounts and cannot withdraw, so their stays set the clock: two years after the last
     * night they booked (any status), or after registering if they never booked. The row stays for the
     * stays that point at it, but its name and phone number go. The phone column is NOT NULL and
     * unique, so it holds '#<id>', which no normalized phone number (digits and '+') can match.
     */
    private fun redactExpiredSeasonHouseGuests(lastStayCutoff: java.time.LocalDate, registeredCutoff: Timestamp): Int {
        val eligibleIds = jdbcTemplate.queryForList(
            """
            SELECT g.id
            FROM guests g
            LEFT JOIN reservations r ON r.guest_id = g.id
            LEFT JOIN reservation_days d ON d.id = r.reservation_day_id
            WHERE g.normalized_phone_number NOT LIKE '#%'
            GROUP BY g.id, g.created_at
            HAVING (MAX(d.reservation_date) IS NULL AND g.created_at < ?)
                OR MAX(d.reservation_date) < ?
            """.trimIndent(),
            Long::class.java,
            registeredCutoff,
            java.sql.Date.valueOf(lastStayCutoff)
        )
        if (eligibleIds.isEmpty()) return 0

        val placeholders = eligibleIds.joinToString(",") { "?" }
        val idsArray = eligibleIds.toTypedArray<Any>()
        jdbcTemplate.update(
            """
            UPDATE stay_charges sc
            JOIN reservations r ON r.id = sc.reservation_id
            SET sc.depositor_name = NULL, sc.note = NULL
            WHERE r.guest_id IN ($placeholders)
              AND (sc.depositor_name IS NOT NULL OR sc.note IS NOT NULL)
            """.trimIndent(),
            *idsArray
        )
        jdbcTemplate.update(
            "UPDATE reservations SET manager_memo = NULL WHERE guest_id IN ($placeholders) AND manager_memo IS NOT NULL",
            *idsArray
        )
        return jdbcTemplate.update(
            "UPDATE guests SET name = '삭제된 게스트', normalized_phone_number = CONCAT('#', id) WHERE id IN ($placeholders)",
            *idsArray
        )
    }

    private fun scrubDeletedAccountResidualPii(now: Timestamp, cutoff: Timestamp): Int {
        var affected = 0
        affected += jdbcTemplate.update(
            """
            UPDATE stay_charges sc
            JOIN reservations r ON r.id = sc.reservation_id
            JOIN accounts a ON a.id = r.participant_account_id
            SET sc.depositor_name = NULL, sc.note = NULL
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND (sc.depositor_name IS NOT NULL OR sc.note IS NOT NULL)
            """.trimIndent(),
            cutoff
        )
        affected += jdbcTemplate.update(
            """
            UPDATE stay_charges sc
            JOIN member_season_passes msp ON msp.id = sc.member_season_pass_id
            JOIN crew_memberships cm ON cm.id = msp.membership_id
            JOIN accounts a ON a.id = cm.account_id
            SET sc.depositor_name = NULL, sc.note = NULL
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND (sc.depositor_name IS NOT NULL OR sc.note IS NOT NULL)
            """.trimIndent(),
            cutoff
        )
        affected += jdbcTemplate.update(
            """
            UPDATE reservations r
            JOIN accounts a ON a.id = r.participant_account_id
            SET r.manager_memo = NULL
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND r.manager_memo IS NOT NULL
            """.trimIndent(),
            cutoff
        )
        affected += jdbcTemplate.update(
            """
            UPDATE crew_member_manager_notes n
            JOIN crew_memberships cm ON cm.id = n.membership_id
            JOIN accounts a ON a.id = cm.account_id
            SET n.content = '[삭제됨]',
                n.deleted_at = COALESCE(n.deleted_at, ?)
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND n.content <> '[삭제됨]'
            """.trimIndent(),
            now,
            cutoff
        )
        affected += jdbcTemplate.update(
            """
            UPDATE event_participant_consents c
            JOIN event_participants ep ON ep.id = c.event_participant_id
            JOIN accounts a ON a.id = ep.user_id
            SET c.response_text = NULL,
                c.ip_address = NULL,
                c.user_agent = NULL
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND (c.response_text IS NOT NULL OR c.ip_address IS NOT NULL OR c.user_agent IS NOT NULL)
            """.trimIndent(),
            cutoff
        )
        // Unsubmitted answers (often a phone number) are not part of the submitted consent rows above.
        affected += jdbcTemplate.update(
            """
            UPDATE event_participant_consent_drafts d
            JOIN event_participants ep ON ep.id = d.event_participant_id
            JOIN accounts a ON a.id = ep.user_id
            SET d.response_text = NULL
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND d.response_text IS NOT NULL
            """.trimIndent(),
            cutoff
        )
        affected += jdbcTemplate.update(
            """
            UPDATE event_participants ep
            JOIN accounts a ON a.id = ep.user_id
            SET ep.manager_memo = NULL,
                ep.declared_school_name = NULL,
                ep.declared_crew_name = NULL
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
              AND (ep.manager_memo IS NOT NULL OR ep.declared_school_name IS NOT NULL OR ep.declared_crew_name IS NOT NULL)
            """.trimIndent(),
            cutoff
        )
        // Consent history is evidence kept with the rest of the withdrawn member's records.
        affected += jdbcTemplate.update(
            """
            DELETE c
            FROM account_consents c
            JOIN accounts a ON a.id = c.account_id
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
            """.trimIndent(),
            cutoff
        )
        affected += jdbcTemplate.update(
            """
            DELETE rs
            FROM refresh_sessions rs
            JOIN accounts a ON a.id = rs.account_id
            WHERE a.status = 'DELETED'
              AND a.updated_at < ?
            """.trimIndent(),
            cutoff
        )
        return affected
    }
}

@Component
@ConditionalOnProperty(
    prefix = "boardbuddy.background-jobs",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true
)
class PrivacyRetentionScheduler(private val service: PrivacyRetentionService) {
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    fun run() {
        service.runRetentionPass()
    }
}
