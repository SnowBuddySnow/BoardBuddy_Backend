package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.sql.Timestamp
import java.time.LocalDate
import java.time.LocalDateTime

@SpringBootTest
class PrivacyRetentionIntegrationTest {

    companion object {
        private val mysql = IntegrationMySql("privacy_retention")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired lateinit var retentionService: PrivacyRetentionService
    @Autowired lateinit var accountDeletionService: AccountDeletionService
    @Autowired lateinit var accountRepository: AccountRepository
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var crewRepository: CoreCrewRepository
    @Autowired lateinit var reservationDayRepository: ReservationDayRepository

    @Test
    fun accountDeletionDeletesRefreshSessionsImmediately() {
        val account = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val accountId = account.id!!
        val now = Timestamp.valueOf(LocalDateTime.of(2026, 12, 9, 10, 0))
        jdbcTemplate.update(
            "INSERT INTO refresh_sessions (id, account_id, created_at) VALUES (?, ?, ?)",
            "sess-immediate-1", accountId, now
        )
        jdbcTemplate.update(
            "INSERT INTO refresh_tokens (token_hash, session_id, expires_at) VALUES (?, ?, ?)",
            "a".repeat(64), "sess-immediate-1", Timestamp.valueOf(LocalDateTime.of(2026, 12, 16, 10, 0))
        )

        accountDeletionService.deleteForFreshSignup(accountId)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_sessions WHERE account_id = ?",
                Int::class.java,
                accountId
            )
        ).isEqualTo(0)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE session_id = ?",
                Int::class.java,
                "sess-immediate-1"
            )
        ).isEqualTo(0)
    }

    @Test
    fun retentionPassPurgesOldChallengesRedactsExpiredNonMembersAndScrubsYearOldDeletedAccounts() {
        val now = LocalDateTime.of(2026, 12, 9, 12, 0)
        val oldChallengeTs = Timestamp.valueOf(now.minusDays(8))
        val freshChallengeTs = Timestamp.valueOf(now.minusDays(2))

        val hostAccount = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val oldDeletedAccount = accountRepository.save(Account(status = AccountStatus.DELETED))
        val recentDeletedAccount = accountRepository.save(Account(status = AccountStatus.DELETED))

        // Backdate oldDeletedAccount.updated_at > 1 year ago; keep recentDeletedAccount < 1 year ago
        jdbcTemplate.update(
            "UPDATE accounts SET updated_at = ? WHERE id = ?",
            Timestamp.valueOf(now.minusYears(1).minusDays(1)),
            oldDeletedAccount.id!!
        )
        jdbcTemplate.update(
            "UPDATE accounts SET updated_at = ? WHERE id = ?",
            Timestamp.valueOf(now.minusMonths(6)),
            recentDeletedAccount.id!!
        )

        // 1) Verification challenges (7-day retention)
        jdbcTemplate.update(
            """
            INSERT INTO phone_verification_challenges
            (id, purpose, requested_account_id, normalized_phone_number, code_hash, failed_attempts, expires_at, created_at, updated_at, version)
            VALUES (?, 'ACCOUNT_SIGNUP', ?, '+821011112222', ?, 0, ?, ?, ?, 0)
            """.trimIndent(),
            "old-phone-challenge-0000000000000001", hostAccount.id!!, "1".repeat(64), oldChallengeTs, oldChallengeTs, oldChallengeTs
        )
        jdbcTemplate.update(
            """
            INSERT INTO phone_verification_challenges
            (id, purpose, requested_account_id, normalized_phone_number, code_hash, failed_attempts, expires_at, created_at, updated_at, version)
            VALUES (?, 'ACCOUNT_SIGNUP', ?, '+821011113333', ?, 0, ?, ?, ?, 0)
            """.trimIndent(),
            "new-phone-challenge-0000000000000002", hostAccount.id!!, "2".repeat(64), freshChallengeTs, freshChallengeTs, freshChallengeTs
        )

        // 2) Events + Non-member profiles (30-day redaction after event end)
        jdbcTemplate.update(
            "INSERT INTO event_organizer_groups (public_code, name) VALUES ('EG-RET00001', '테스트 호스트 그룹')"
        )
        val organizerGroupId = jdbcTemplate.queryForObject(
            "SELECT id FROM event_organizer_groups WHERE public_code = 'EG-RET00001'",
            Long::class.java
        )!!
        jdbcTemplate.update(
            """
            INSERT INTO events (public_code, title, activity_type, planning_mode, starts_at, ends_at, capacity,
                is_kusbf_associated, payment_required, status, visibility_type, join_policy, created_by_user_id, organizer_group_id)
            VALUES ('EV-OLD00001', '지난 이벤트', 'GENERAL', 'MANAGER_PLANNED', ?, ?, 20, 0, 0, 'OPEN', 'PUBLIC', 'OPEN', ?, ?)
            """.trimIndent(),
            Timestamp.valueOf(now.minusDays(40)), Timestamp.valueOf(now.minusDays(35)), hostAccount.id!!, organizerGroupId
        )
        val oldEventId = jdbcTemplate.queryForObject(
            "SELECT id FROM events WHERE public_code = 'EV-OLD00001'",
            Long::class.java
        )!!
        jdbcTemplate.update(
            """
            INSERT INTO events (public_code, title, activity_type, planning_mode, starts_at, ends_at, capacity,
                is_kusbf_associated, payment_required, status, visibility_type, join_policy, created_by_user_id, organizer_group_id)
            VALUES ('EV-NEW00002', '최근 이벤트', 'GENERAL', 'MANAGER_PLANNED', ?, ?, 20, 0, 0, 'OPEN', 'PUBLIC', 'OPEN', ?, ?)
            """.trimIndent(),
            Timestamp.valueOf(now.minusDays(10)), Timestamp.valueOf(now.minusDays(5)), hostAccount.id!!, organizerGroupId
        )
        val recentEventId = jdbcTemplate.queryForObject(
            "SELECT id FROM events WHERE public_code = 'EV-NEW00002'",
            Long::class.java
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO non_member_profiles
            (public_code, normalized_phone_number, phone_fingerprint, phone_last_digits, name, affiliated_school_name, affiliated_crew_name)
            VALUES ('NM-OLD00001', '+821044445555', ?, '5555', '홍길동', '한국대', '스노우크루')
            """.trimIndent(),
            "3".repeat(64)
        )
        val oldNonMemberId = jdbcTemplate.queryForObject(
            "SELECT id FROM non_member_profiles WHERE public_code = 'NM-OLD00001'",
            Long::class.java
        )!!
        jdbcTemplate.update(
            """
            INSERT INTO event_non_member_participants
            (public_code, event_id, non_member_id, declared_school_name, declared_crew_name, status, manager_memo, privacy_version)
            VALUES ('NP-OLD00001', ?, ?, '한국대', '스노우크루', 'JOINED', '비회원 메모', 1)
            """.trimIndent(),
            oldEventId, oldNonMemberId
        )

        jdbcTemplate.update(
            """
            INSERT INTO non_member_profiles
            (public_code, normalized_phone_number, phone_fingerprint, phone_last_digits, name, affiliated_school_name, affiliated_crew_name)
            VALUES ('NM-NEW00002', '+821066667777', ?, '7777', '김최근', '서울대', '보드크루')
            """.trimIndent(),
            "4".repeat(64)
        )
        val recentNonMemberId = jdbcTemplate.queryForObject(
            "SELECT id FROM non_member_profiles WHERE public_code = 'NM-NEW00002'",
            Long::class.java
        )!!
        jdbcTemplate.update(
            """
            INSERT INTO event_non_member_participants
            (public_code, event_id, non_member_id, declared_school_name, declared_crew_name, status, manager_memo, privacy_version)
            VALUES ('NP-NEW00002', ?, ?, '서울대', '보드크루', 'JOINED', '유지 메모', 1)
            """.trimIndent(),
            recentEventId, recentNonMemberId
        )

        // 3) Deleted account residual free-text PII (>1 year vs <1 year)
        jdbcTemplate.update(
            """
            INSERT INTO event_consent_items
            (public_code, event_id, category, title, content, content_hash, response_type, is_required, display_order, document_version, created_by_account_id)
            VALUES ('CI-RET00001', ?, 'SAFETY', '추가 확인', '내용', ?, 'TEXT', 1, 1, 1, ?)
            """.trimIndent(),
            oldEventId, "5".repeat(64), hostAccount.id!!
        )
        val consentItemId = jdbcTemplate.queryForObject(
            "SELECT id FROM event_consent_items WHERE event_id = ? LIMIT 1",
            Long::class.java,
            oldEventId
        )!!
        jdbcTemplate.update(
            """
            INSERT INTO event_participants
            (public_code, event_id, user_id, status, manager_memo, declared_school_name, declared_crew_name)
            VALUES ('EP-OLD00001', ?, ?, 'CANCELLED', '탈퇴 회원 메모', '한국대', '크루A')
            """.trimIndent(),
            oldEventId, oldDeletedAccount.id!!
        )
        val oldParticipantId = jdbcTemplate.queryForObject(
            "SELECT id FROM event_participants WHERE public_code = 'EP-OLD00001'",
            Long::class.java
        )!!
        jdbcTemplate.update(
            """
            INSERT INTO event_participant_consents
            (event_participant_id, consent_item_id, agreed, response_text, document_version, title_snapshot, content_snapshot, content_hash, responded_at, ip_address, user_agent)
            VALUES (?, ?, 1, '비상연락처 010-9999-8888', 1, '추가 확인', '내용', ?, ?, '203.0.113.10', 'Mozilla/5.0 Test')
            """.trimIndent(),
            oldParticipantId, consentItemId, "5".repeat(64), Timestamp.valueOf(now.minusYears(1).minusDays(10))
        )

        jdbcTemplate.update(
            """
            INSERT INTO event_participants
            (public_code, event_id, user_id, status, manager_memo, declared_school_name, declared_crew_name)
            VALUES ('EP-NEW00002', ?, ?, 'CANCELLED', '보관기간 내 메모', '연세대', '크루B')
            """.trimIndent(),
            oldEventId, recentDeletedAccount.id!!
        )

        val summary = retentionService.runRetentionPass(now)

        assertThat(summary.purgedVerificationChallenges).isGreaterThanOrEqualTo(1)
        assertThat(summary.redactedNonMemberProfiles).isEqualTo(1)
        assertThat(summary.scrubbedDeletedAccountRecords).isGreaterThanOrEqualTo(2)

        // Challenge 7-day purge verification
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM phone_verification_challenges WHERE id = 'old-phone-challenge-0000000000000001'",
                Int::class.java
            )
        ).isEqualTo(0)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM phone_verification_challenges WHERE id = 'new-phone-challenge-0000000000000002'",
                Int::class.java
            )
        ).isEqualTo(1)

        // Non-member 30-day redaction verification
        val oldNm = jdbcTemplate.queryForMap(
            "SELECT name, normalized_phone_number, redacted_at FROM non_member_profiles WHERE id = ?",
            oldNonMemberId
        )
        assertThat(oldNm["name"]).isNull()
        assertThat(oldNm["normalized_phone_number"]).isNull()
        assertThat(oldNm["redacted_at"]).isNotNull()

        val recentNm = jdbcTemplate.queryForMap(
            "SELECT name, redacted_at FROM non_member_profiles WHERE id = ?",
            recentNonMemberId
        )
        assertThat(recentNm["name"]).isEqualTo("김최근")
        assertThat(recentNm["redacted_at"]).isNull()

        // Deleted account 1-year scrub verification
        val scrubbedConsent = jdbcTemplate.queryForMap(
            "SELECT response_text, ip_address, user_agent FROM event_participant_consents WHERE event_participant_id = ?",
            oldParticipantId
        )
        assertThat(scrubbedConsent["response_text"]).isNull()
        assertThat(scrubbedConsent["ip_address"]).isNull()
        assertThat(scrubbedConsent["user_agent"]).isNull()

        val scrubbedEp = jdbcTemplate.queryForMap(
            "SELECT manager_memo, declared_school_name FROM event_participants WHERE id = ?",
            oldParticipantId
        )
        assertThat(scrubbedEp["manager_memo"]).isNull()
        assertThat(scrubbedEp["declared_school_name"]).isNull()

        val retainedEp = jdbcTemplate.queryForMap(
            "SELECT manager_memo FROM event_participants WHERE public_code = 'EP-NEW00002'"
        )
        assertThat(retainedEp["manager_memo"]).isEqualTo("보관기간 내 메모")
    }

    @Test
    fun eventOnlyAnswersGoThirtyDaysAfterEachEventAndDraftsGoOnWithdrawal() {
        val now = LocalDateTime.of(2026, 12, 9, 12, 0)
        val hash = "6".repeat(64)
        val member = accountRepository.save(Account(status = AccountStatus.ACTIVE)).id!!
        fun id(table: String, code: String) =
            jdbcTemplate.queryForObject("SELECT id FROM $table WHERE public_code = ?", Long::class.java, code)!!
        jdbcTemplate.update("INSERT INTO event_organizer_groups (public_code, name) VALUES ('EG-ANS00001', '답변 보관 그룹')")
        val group = id("event_organizer_groups", "EG-ANS00001")
        jdbcTemplate.update(
            "INSERT INTO non_member_profiles (public_code, normalized_phone_number, phone_fingerprint, phone_last_digits, name) VALUES ('NM-ANS00001', '+821055550001', ?, '0001', '비회원')",
            "e".repeat(64)
        )
        val nonMember = id("non_member_profiles", "NM-ANS00001")
        val categories = PrivacyRetentionService.EVENT_ONLY_ANSWER_CATEGORIES.map { it.name } + "OTHER"

        /** One event with a member (submitted answers and drafts) and a non-member answering every category. */
        fun event(n: Int, startsAt: LocalDateTime, endsAt: LocalDateTime?, status: String = "OPEN"): Long {
            jdbcTemplate.update(
                """
                INSERT INTO events (public_code, title, activity_type, planning_mode, starts_at, ends_at, capacity,
                    is_kusbf_associated, payment_required, status, visibility_type, join_policy, created_by_user_id, organizer_group_id)
                VALUES (?, '답변 보관', 'GENERAL', 'MANAGER_PLANNED', ?, ?, 20, 0, 0, ?, 'PUBLIC', 'INSTANT', ?, ?)
                """.trimIndent(),
                "EV-ANS0000$n", Timestamp.valueOf(startsAt), endsAt?.let(Timestamp::valueOf), status, member, group
            )
            val eventId = id("events", "EV-ANS0000$n")
            jdbcTemplate.update("INSERT INTO event_participants (public_code, event_id, user_id, status) VALUES (?, ?, ?, 'JOINED')", "EP-ANS0000$n", eventId, member)
            jdbcTemplate.update(
                "INSERT INTO event_non_member_participants (public_code, event_id, non_member_id, declared_school_name, declared_crew_name, status) VALUES (?, ?, ?, '학교', '크루', 'JOINED')",
                "NP-ANS0000$n", eventId, nonMember
            )
            val participant = id("event_participants", "EP-ANS0000$n")
            val guest = id("event_non_member_participants", "NP-ANS0000$n")
            categories.forEachIndexed { i, category ->
                jdbcTemplate.update(
                    """
                    INSERT INTO event_consent_items (public_code, event_id, category, title, content, content_hash, response_type, is_required, display_order, created_by_account_id)
                    VALUES (?, ?, ?, '항목', '내용', ?, 'TEXT', 0, ?, ?)
                    """.trimIndent(),
                    "CI-ANS000$n$i", eventId, category, hash, i, member
                )
                val item = id("event_consent_items", "CI-ANS000$n$i")
                listOf("event_participant_consents" to ("event_participant_id" to participant),
                    "event_non_member_consents" to ("event_non_member_participant_id" to guest)).forEach { (table, owner) ->
                    jdbcTemplate.update(
                        """
                        INSERT INTO $table (${owner.first}, consent_item_id, agreed, response_text, document_version, title_snapshot, content_snapshot, content_hash, responded_at)
                        VALUES (?, ?, 1, ?, 1, '항목', '내용', ?, ?)
                        """.trimIndent(),
                        owner.second, item, category, hash, Timestamp.valueOf(startsAt.minusDays(3))
                    )
                }
                jdbcTemplate.update(
                    "INSERT INTO event_participant_consent_drafts (event_participant_id, consent_item_id, agreed, response_text, document_version, content_hash) VALUES (?, ?, 1, ?, 1, ?)",
                    participant, item, category, hash
                )
            }
            return eventId
        }
        fun kept(table: String, eventId: Long): List<String> = jdbcTemplate.queryForList(
            "SELECT c.response_text FROM $table c JOIN event_consent_items i ON i.id = c.consent_item_id WHERE i.event_id = ? AND c.agreed = 1 AND c.response_text IS NOT NULL ORDER BY i.display_order",
            String::class.java, eventId
        )
        val tables = listOf("event_participant_consents", "event_participant_consent_drafts", "event_non_member_consents")

        val ended = event(1, now.minusDays(33), now.minusDays(30).minusSeconds(1))
        // Checkbox answers have no text at all, so they must be found by the tick alone.
        tables.forEach { table ->
            jdbcTemplate.update(
                "UPDATE $table c JOIN event_consent_items i ON i.id = c.consent_item_id SET c.response_text = NULL WHERE i.event_id = ? AND i.category = 'MEDICATION_INFORMATION'", ended
            )
        }
        val atLimit = event(2, now.minusDays(33), now.minusDays(30))
        val noEnd = event(3, now.minusDays(31), null)
        val canceled = event(4, now.minusDays(40), now.minusDays(38), "CANCELLED")

        val summary = retentionService.runRetentionPass(now)

        // Three events with four purged categories in three tables each.
        assertThat(summary.purgedEventAnswers).isEqualTo(36)
        tables.forEach { table ->
            listOf(ended, noEnd, canceled).forEach { assertThat(kept(table, it)).containsExactly("OTHER") }
            assertThat(kept(table, atLimit)).isEqualTo(categories)
            // A ticked box is the answer itself for health items and goes too; elsewhere it is a consent and stays.
            fun ticked(eventId: Long) = jdbcTemplate.queryForList(
                "SELECT i.category FROM $table c JOIN event_consent_items i ON i.id = c.consent_item_id WHERE i.event_id = ? AND c.agreed = 1 ORDER BY i.display_order",
                String::class.java, eventId
            )
            assertThat(ticked(ended)).containsExactly("SENSITIVE_INFORMATION", "EMERGENCY_CONTACT", "OTHER")
            assertThat(ticked(atLimit)).isEqualTo(categories)
        }
        assertThat(retentionService.runRetentionPass(now).purgedEventAnswers).isZero()

        accountDeletionService.deleteForFreshSignup(member)
        assertThat(kept("event_participant_consent_drafts", atLimit)).isEmpty()
        assertThat(kept("event_participant_consents", atLimit)).isEqualTo(categories)
    }

    @Test
    fun retentionPassRedactsSeasonHouseGuestsTwoYearsAfterTheirLastStay() {
        val now = LocalDateTime.of(2026, 12, 9, 12, 0)
        val host = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val crew = crewRepository.save(
            CoreCrew(
                name = "Guest Retention Crew", status = CrewStatus.ACTIVE, seasonHouseActive = true,
                dailyCapacity = 10, capacityLimited = true, reservationPeriodLimitDays = 30,
                crewPinHash = "hash", crewPin = "4321"
            )
        )
        val house = crew.requireActiveSeasonHouse()
        val oldDay = reservationDayRepository.save(ReservationDay(seasonHouse = house, reservationDate = LocalDate.of(2024, 12, 1)))
        val recentDay = reservationDayRepository.save(ReservationDay(seasonHouse = house, reservationDate = LocalDate.of(2025, 6, 10)))

        fun guest(code: String, name: String, phone: String, createdAt: LocalDateTime): Long {
            jdbcTemplate.update(
                "INSERT INTO guests (public_code, name, normalized_phone_number, phone_verified_at, created_at) VALUES (?, ?, ?, ?, ?)",
                code, name, phone, Timestamp.valueOf(createdAt), Timestamp.valueOf(createdAt)
            )
            return jdbcTemplate.queryForObject("SELECT id FROM guests WHERE public_code = ?", Long::class.java, code)!!
        }
        fun stay(code: String, dayId: Long, guestId: Long, status: String): Long {
            jdbcTemplate.update(
                """
                INSERT INTO reservations (public_code, reservation_day_id, booking_crew_id, guest_id, requested_by_account_id, status, manager_memo)
                VALUES (?, ?, ?, ?, ?, ?, '게스트 메모')
                """.trimIndent(),
                code, dayId, crew.id!!, guestId, host.id!!, status
            )
            val reservationId = jdbcTemplate.queryForObject("SELECT id FROM reservations WHERE public_code = ?", Long::class.java, code)!!
            jdbcTemplate.update(
                "INSERT INTO stay_charges (charge_kind, reservation_id, amount_krw, payment_status, depositor_name, note) VALUES ('STAY_USAGE_FEE', ?, 20000, 'PAID', '입금자', '정산 메모')",
                reservationId
            )
            return reservationId
        }

        // Last stayed more than two years ago.
        val expired = guest("GU-RET00001", "오래된게스트", "+821012340001", now.minusYears(3))
        val expiredStay = stay("RS-RET00001", oldDay.id!!, expired, "CONFIRMED")
        // Last stayed 18 months ago (after an older cancelled booking): kept for two years.
        val recent = guest("GU-RET00002", "최근게스트", "+821012340002", now.minusYears(3))
        stay("RS-RET00002", oldDay.id!!, recent, "CANCELED")
        val recentStay = stay("RS-RET00003", recentDay.id!!, recent, "CONFIRMED")
        // Never booked: redacted two years after registering, kept before that.
        val unusedOld = guest("GU-RET00003", "미사용게스트", "+821012340003", now.minusYears(2).minusDays(1))
        val unusedNew = guest("GU-RET00004", "신규게스트", "+821012340004", now.minusMonths(18))

        val summary = retentionService.runRetentionPass(now)
        assertThat(summary.redactedSeasonHouseGuests).isEqualTo(2)

        fun guestRow(id: Long) = jdbcTemplate.queryForMap("SELECT name, normalized_phone_number FROM guests WHERE id = ?", id)
        assertThat(guestRow(expired)).containsEntry("name", "삭제된 게스트").containsEntry("normalized_phone_number", "#$expired")
        assertThat(guestRow(unusedOld)).containsEntry("name", "삭제된 게스트").containsEntry("normalized_phone_number", "#$unusedOld")
        assertThat(guestRow(recent)).containsEntry("name", "최근게스트").containsEntry("normalized_phone_number", "+821012340002")
        assertThat(guestRow(unusedNew)).containsEntry("name", "신규게스트")

        fun stayRow(id: Long) = jdbcTemplate.queryForMap(
            "SELECT r.manager_memo, sc.depositor_name, sc.note, sc.amount_krw FROM reservations r JOIN stay_charges sc ON sc.reservation_id = r.id WHERE r.id = ?", id
        )
        assertThat(stayRow(expiredStay)).containsEntry("manager_memo", null).containsEntry("depositor_name", null).containsEntry("note", null)
        assertThat(stayRow(expiredStay)["amount_krw"]).isEqualTo(20000)
        assertThat(stayRow(recentStay)).containsEntry("manager_memo", "게스트 메모").containsEntry("depositor_name", "입금자")

        // A second pass finds nothing new.
        assertThat(retentionService.runRetentionPass(now).redactedSeasonHouseGuests).isEqualTo(0)
    }

    @Test
    fun retentionPassErasesConvertedNonMemberOriginalsAndConsentDraftsOnceTheAccountIsAYearGone() {
        val now = LocalDateTime.of(2026, 12, 9, 12, 0)
        val host = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val activeMember = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val goneLongAgo = accountRepository.save(Account(status = AccountStatus.DELETED))
        val goneRecently = accountRepository.save(Account(status = AccountStatus.DELETED))
        jdbcTemplate.update("UPDATE accounts SET updated_at = ? WHERE id = ?", Timestamp.valueOf(now.minusYears(1).minusDays(1)), goneLongAgo.id!!)
        jdbcTemplate.update("UPDATE accounts SET updated_at = ? WHERE id = ?", Timestamp.valueOf(now.minusMonths(6)), goneRecently.id!!)

        jdbcTemplate.update("INSERT INTO event_organizer_groups (public_code, name) VALUES ('EG-ERA00001', '파기 테스트 그룹')")
        val groupId = jdbcTemplate.queryForObject("SELECT id FROM event_organizer_groups WHERE public_code = 'EG-ERA00001'", Long::class.java)!!
        // The event ended long ago, so only the account's own state decides what is kept.
        jdbcTemplate.update(
            """
            INSERT INTO events (public_code, title, activity_type, planning_mode, starts_at, ends_at, capacity,
                is_kusbf_associated, payment_required, status, visibility_type, join_policy, created_by_user_id, organizer_group_id)
            VALUES ('EV-ERA00001', '파기 테스트 이벤트', 'GENERAL', 'MANAGER_PLANNED', ?, ?, 20, 0, 0, 'OPEN', 'PUBLIC', 'OPEN', ?, ?)
            """.trimIndent(),
            Timestamp.valueOf(now.minusDays(400)), Timestamp.valueOf(now.minusDays(399)), host.id!!, groupId
        )
        val eventId = jdbcTemplate.queryForObject("SELECT id FROM events WHERE public_code = 'EV-ERA00001'", Long::class.java)!!
        jdbcTemplate.update(
            """
            INSERT INTO event_consent_items
            (public_code, event_id, category, title, content, content_hash, response_type, is_required, display_order, document_version, created_by_account_id)
            VALUES ('CI-ERA00001', ?, 'SAFETY', '추가 확인', '내용', ?, 'TEXT', 1, 1, 1, ?)
            """.trimIndent(),
            eventId, "6".repeat(64), host.id!!
        )
        val consentItemId = jdbcTemplate.queryForObject("SELECT id FROM event_consent_items WHERE public_code = 'CI-ERA00001'", Long::class.java)!!

        class Owner(val nonMemberId: Long, val participantId: Long, val enmpId: Long)

        // A non-member who later converted to [account]: the original profile, participation and consent
        // stay (conversion only links them), and the member then drafts a consent answer of their own.
        fun owner(tag: String, account: Account, digit: String): Owner {
            jdbcTemplate.update(
                """
                INSERT INTO non_member_profiles
                (public_code, normalized_phone_number, phone_fingerprint, phone_last_digits, name, affiliated_school_name,
                 affiliated_crew_name, converted_account_id, converted_at)
                VALUES (?, ?, ?, ?, ?, '한국대', '스노우크루', ?, ?)
                """.trimIndent(),
                "NM-$tag", "+82102000${digit.repeat(4)}", digit.repeat(64), digit.repeat(4), "원본$tag", account.id!!,
                Timestamp.valueOf(now.minusDays(380))
            )
            val nonMemberId = jdbcTemplate.queryForObject("SELECT id FROM non_member_profiles WHERE public_code = ?", Long::class.java, "NM-$tag")!!
            jdbcTemplate.update(
                """
                INSERT INTO event_non_member_participants
                (public_code, event_id, non_member_id, declared_school_name, declared_crew_name, status, manager_memo, privacy_version)
                VALUES (?, ?, ?, '한국대', '스노우크루', 'JOINED', '비회원 원본 메모', 1)
                """.trimIndent(),
                "NP-$tag", eventId, nonMemberId
            )
            val enmpId = jdbcTemplate.queryForObject("SELECT id FROM event_non_member_participants WHERE public_code = ?", Long::class.java, "NP-$tag")!!
            jdbcTemplate.update(
                """
                INSERT INTO event_non_member_consents
                (event_non_member_participant_id, consent_item_id, agreed, response_text, document_version, title_snapshot, content_snapshot, content_hash, responded_at)
                VALUES (?, ?, 1, '원본 비상연락처 010-1111-2222', 1, '추가 확인', '내용', ?, ?)
                """.trimIndent(),
                enmpId, consentItemId, "6".repeat(64), Timestamp.valueOf(now.minusDays(390))
            )
            jdbcTemplate.update(
                "INSERT INTO event_participants (public_code, event_id, user_id, status, manager_memo) VALUES (?, ?, ?, 'CANCELLED', '회원 메모')",
                "EP-$tag", eventId, account.id!!
            )
            val participantId = jdbcTemplate.queryForObject("SELECT id FROM event_participants WHERE public_code = ?", Long::class.java, "EP-$tag")!!
            jdbcTemplate.update(
                """
                INSERT INTO event_participant_consent_drafts
                (event_participant_id, consent_item_id, agreed, response_text, document_version, content_hash)
                VALUES (?, ?, 1, '초안 비상연락처 010-3333-4444', 1, ?)
                """.trimIndent(),
                participantId, consentItemId, "6".repeat(64)
            )
            return Owner(nonMemberId, participantId, enmpId)
        }

        val gone = owner("ERA00001", goneLongAgo, "7")
        val recent = owner("ERA00002", goneRecently, "8")
        val active = owner("ERA00003", activeMember, "9")

        val summary = retentionService.runRetentionPass(now)
        assertThat(summary.redactedNonMemberProfiles).isEqualTo(1)

        fun profile(o: Owner) = jdbcTemplate.queryForMap(
            "SELECT name, normalized_phone_number, phone_fingerprint, phone_last_digits, affiliated_school_name, affiliated_crew_name, redacted_at FROM non_member_profiles WHERE id = ?",
            o.nonMemberId
        )
        fun originalParticipation(o: Owner) = jdbcTemplate.queryForMap(
            "SELECT p.manager_memo, p.declared_school_name, c.response_text FROM event_non_member_participants p JOIN event_non_member_consents c ON c.event_non_member_participant_id = p.id WHERE p.id = ?",
            o.enmpId
        )
        fun draft(o: Owner) = jdbcTemplate.queryForObject(
            "SELECT response_text FROM event_participant_consent_drafts WHERE event_participant_id = ?", String::class.java, o.participantId
        )

        // The member withdrew more than a year ago: the original non-member records and the draft go.
        assertThat(profile(gone)).containsEntry("name", null).containsEntry("normalized_phone_number", null)
            .containsEntry("phone_fingerprint", null).containsEntry("phone_last_digits", null)
            .containsEntry("affiliated_school_name", null).containsEntry("affiliated_crew_name", null)
        assertThat(profile(gone)["redacted_at"]).isNotNull()
        assertThat(originalParticipation(gone)).containsEntry("manager_memo", null).containsEntry("response_text", null)
        assertThat(originalParticipation(gone)["declared_school_name"]).isEqualTo("비식별화")
        assertThat(draft(gone)).isNull()

        // Withdrawn less than a year ago, or still a member: nothing is touched.
        for (kept in listOf(recent, active)) {
            assertThat(profile(kept)["name"]).isNotNull()
            assertThat(profile(kept)["normalized_phone_number"]).isNotNull()
            assertThat(profile(kept)["redacted_at"]).isNull()
            assertThat(originalParticipation(kept)).containsEntry("manager_memo", "비회원 원본 메모")
                .containsEntry("response_text", "원본 비상연락처 010-1111-2222")
            assertThat(draft(kept)).isEqualTo("초안 비상연락처 010-3333-4444")
        }

        // A second pass finds nothing new.
        assertThat(retentionService.runRetentionPass(now).redactedNonMemberProfiles).isEqualTo(0)
    }
}
