package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.AttendanceRecord
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface AttendanceRecordRepository : JpaRepository<AttendanceRecord, Long> {
    fun findByParticipant(participant: EventParticipant): Optional<AttendanceRecord>
}
