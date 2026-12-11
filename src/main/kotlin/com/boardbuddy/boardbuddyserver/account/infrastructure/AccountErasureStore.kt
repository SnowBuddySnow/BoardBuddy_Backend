package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class AccountErasureStore(private val jdbcTemplate: JdbcTemplate) {

    fun deleteNotificationEndpoints(accountId: Long) {
        // Unimplemented notification_devices / notification_preferences tables were removed from the 3NF schema.
        jdbcTemplate.update("DELETE FROM notification_receipts WHERE account_id = ?", accountId)
    }

    fun deleteRefreshSessions(accountId: Long) {
        // Cascade FK removes child refresh_tokens rows together with the account's sessions.
        jdbcTemplate.update("DELETE FROM refresh_sessions WHERE account_id = ?", accountId)
    }
}
