package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class AccountErasureStore(private val jdbcTemplate: JdbcTemplate) {

    fun deleteNotificationEndpoints(accountId: Long) {
        jdbcTemplate.update("DELETE FROM notification_preferences WHERE account_id = ?", accountId)
        // notification_deliveries.device_id becomes NULL through its existing ON DELETE SET NULL rule.
        jdbcTemplate.update("DELETE FROM notification_devices WHERE account_id = ?", accountId)
    }
}
