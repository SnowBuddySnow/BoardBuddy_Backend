package com.boardbuddy.boardbuddyserver.account.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class PrivacyRetentionServiceTest {

    @Test
    fun runRetentionPassExecutesAllRetentionPoliciesAndSkipsNonMemberUpdateWhenNoneEligible() {
        val jdbc = mock<JdbcTemplate>()
        val fixedNow = LocalDateTime.of(2026, 12, 9, 12, 0)
        val clock = Clock.fixed(fixedNow.toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
        val service = PrivacyRetentionService(jdbc, clock)

        whenever(jdbc.update(any<String>(), any<Timestamp>())).thenReturn(1)
        whenever(jdbc.update(any<String>(), any<Timestamp>(), any<Timestamp>())).thenReturn(2)
        whenever(
            jdbc.queryForList(any<String>(), eq(Long::class.java), any<Timestamp>(), any<Timestamp>())
        ).thenReturn(emptyList())

        val summary = service.runRetentionPass()

        assertThat(summary.purgedVerificationChallenges).isEqualTo(3)
        assertThat(summary.purgedExpiredTokens).isEqualTo(3)
        assertThat(summary.redactedNonMemberProfiles).isEqualTo(0)
        assertThat(summary.scrubbedDeletedAccountRecords).isEqualTo(10)
    }

    @Test
    fun runRetentionPassRedactsEligibleNonMemberProfiles() {
        val jdbc = mock<JdbcTemplate>()
        val fixedNow = LocalDateTime.of(2026, 12, 9, 12, 0)
        val clock = Clock.fixed(fixedNow.toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
        val service = PrivacyRetentionService(jdbc, clock)

        whenever(jdbc.update(any<String>(), any<Timestamp>())).thenReturn(0)
        whenever(jdbc.update(any<String>(), any<Timestamp>(), any<Timestamp>())).thenReturn(0)
        whenever(
            jdbc.queryForList(any<String>(), eq(Long::class.java), any<Timestamp>(), any<Timestamp>())
        ).thenReturn(listOf(101L, 102L))
        whenever(jdbc.update(any<String>(), eq(101L), eq(102L))).thenReturn(2)
        whenever(jdbc.update(any<String>(), any<Timestamp>(), eq(101L), eq(102L))).thenReturn(2)

        val summary = service.runRetentionPass()

        assertThat(summary.redactedNonMemberProfiles).isEqualTo(2)
    }

    @Test
    fun schedulerDelegatesToRetentionService() {
        val service = mock<PrivacyRetentionService>()
        PrivacyRetentionScheduler(service).run()
        verify(service).runRetentionPass()
    }
}
