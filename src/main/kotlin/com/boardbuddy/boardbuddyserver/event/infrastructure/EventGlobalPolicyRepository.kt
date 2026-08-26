package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGlobalPolicy
import org.springframework.data.jpa.repository.JpaRepository

interface EventGlobalPolicyRepository : JpaRepository<EventGlobalPolicy, Long>
