package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import org.springframework.data.jpa.repository.JpaRepository

interface CrewEventManagerAssignmentRepository : JpaRepository<CrewEventManagerAssignment, Long> {
    fun findByAccountId(accountId: Long): List<CrewEventManagerAssignment>
}
