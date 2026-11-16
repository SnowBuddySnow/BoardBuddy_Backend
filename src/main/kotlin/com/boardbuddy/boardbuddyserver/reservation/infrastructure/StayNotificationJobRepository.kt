package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.StayNotificationJob
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.*
import java.time.LocalDateTime

interface StayNotificationJobRepository : JpaRepository<StayNotificationJob, Long> {
    @Query("select j.id from StayNotificationJob j where j.processedAt is null and j.dueAt <= :now order by j.dueAt, j.id")
    fun dueIds(now: LocalDateTime, pageable: Pageable): List<Long>
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from StayNotificationJob j where j.id = :id")
    fun lockJob(id: Long): StayNotificationJob?
    fun existsByReservationIdAndType(reservationId: Long, type: String): Boolean
}
