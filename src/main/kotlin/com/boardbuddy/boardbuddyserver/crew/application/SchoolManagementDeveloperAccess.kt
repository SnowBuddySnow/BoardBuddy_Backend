package com.boardbuddy.boardbuddyserver.crew.application

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class SchoolManagementDeveloperAccess(
    @Value("\${boardbuddy.school-management.developer-account-ids:}") configuredAccountIds: String
) {
    private val developerAccountIds: Set<Long> = configuredAccountIds.split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { it.toLong() }
        .toSet()

    fun isDeveloper(accountId: Long?): Boolean {
        if (accountId == null) return false
        return developerAccountIds.contains(accountId)
    }
}
