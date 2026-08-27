package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface ManagerActionLogRepository : JpaRepository<ManagerActionLog, Long> {
    @Query(
        """
        select log from ManagerActionLog log
        where log.managerAccount.id = :accountId or log.targetAccount.id = :accountId
        order by log.createdAt asc
        """
    )
    fun findAllPersonalActivity(@Param("accountId") accountId: Long): List<ManagerActionLog>
}
