package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.util.Optional

interface SeasonHouseRepository : JpaRepository<SeasonHouse, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from SeasonHouse h where h.id = :id")
    fun findForUpdate(id: Long): Optional<SeasonHouse>
}
