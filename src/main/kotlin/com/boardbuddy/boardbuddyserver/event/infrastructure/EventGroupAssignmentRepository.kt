package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGroupAssignment
import org.springframework.data.jpa.repository.JpaRepository

interface EventGroupAssignmentRepository : JpaRepository<EventGroupAssignment, Long> {
    fun findByParentEventIdOrderByAccountIdAsc(parentEventId: Long): List<EventGroupAssignment>
}
