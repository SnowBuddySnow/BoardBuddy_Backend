package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import org.springframework.data.jpa.repository.JpaRepository

interface ManagerActionLogRepository : JpaRepository<ManagerActionLog, Long>
