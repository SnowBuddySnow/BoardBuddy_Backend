package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.StayAnnouncement
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDate

interface StayAnnouncementRepository : JpaRepository<StayAnnouncement, Long> {
    fun findByCrewIdAndRequestKey(crewId: Long, requestKey: String): StayAnnouncement?
    fun findByCrewIdAndStayDateOrderByIdDesc(crewId: Long, stayDate: LocalDate, pageable: Pageable): List<StayAnnouncement>
}
