package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassPlan
import org.springframework.data.jpa.repository.JpaRepository

interface SeasonPassPlanRepository : JpaRepository<SeasonPassPlan, Long> {
    fun findAllByCrewIdOrderByActiveDescStartsOnDescIdDesc(crewId: Long): List<SeasonPassPlan>
}
