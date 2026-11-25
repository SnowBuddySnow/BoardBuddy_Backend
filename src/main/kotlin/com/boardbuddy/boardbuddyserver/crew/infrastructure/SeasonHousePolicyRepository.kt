package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHousePolicy
import org.springframework.data.jpa.repository.JpaRepository

interface SeasonHousePolicyRepository : JpaRepository<SeasonHousePolicy, Long>
