package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.util.Optional

interface SeasonHouseCrewRepository : JpaRepository<SeasonHouseCrew, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from SeasonHouseCrew l where l.crew.id = :crewId and l.status = com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus.ACTIVE")
    fun lockActiveForCrewId(@org.springframework.data.repository.query.Param("crewId") crewId: Long): Optional<SeasonHouseCrew>


    @EntityGraph(attributePaths = ["seasonHouse", "crew"])
    fun findByCrewIdAndStatus(crewId: Long, status: SeasonHouseCrewStatus): Optional<SeasonHouseCrew>

    @EntityGraph(attributePaths = ["seasonHouse", "crew"])
    fun findAllBySeasonHouseIdAndStatusOrderByIdAsc(
        seasonHouseId: Long,
        status: SeasonHouseCrewStatus
    ): List<SeasonHouseCrew>

    @EntityGraph(attributePaths = ["seasonHouse", "crew"])
    fun findBySeasonHouseIdAndCrewIdAndStatus(
        seasonHouseId: Long,
        crewId: Long,
        status: SeasonHouseCrewStatus
    ): Optional<SeasonHouseCrew>

    fun existsBySeasonHouseIdAndCrewIdAndStatus(
        seasonHouseId: Long,
        crewId: Long,
        status: SeasonHouseCrewStatus
    ): Boolean

    fun countBySeasonHouseIdAndStatus(
        seasonHouseId: Long,
        status: SeasonHouseCrewStatus
    ): Long

    @Query(
        """
        select shc.crew.id from SeasonHouseCrew shc
        where shc.seasonHouse.id = :seasonHouseId and shc.status = com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus.ACTIVE
        order by shc.id asc
        """
    )
    fun findActiveCrewIdsBySeasonHouseId(seasonHouseId: Long): List<Long>
}
