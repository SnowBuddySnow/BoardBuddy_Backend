package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.CleaningDraw
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDate

interface CleaningDrawRepository : JpaRepository<CleaningDraw, Long> {
    fun findByCrewIdAndRequestKey(crewId: Long, requestKey: String): CleaningDraw?
    fun findAllByCrewIdAndStayDateAndConfirmedAtIsNotNullOrderByIdDesc(crewId: Long, stayDate: LocalDate): List<CleaningDraw>
}
