package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class AccountErasureStore(private val jdbcTemplate: JdbcTemplate) {

    fun deleteNotificationEndpoints(accountId: Long) {
        // Unimplemented notification_devices / notification_preferences tables were removed from the 3NF schema.
        jdbcTemplate.update("DELETE FROM notification_receipts WHERE account_id = ?", accountId)
    }
}
