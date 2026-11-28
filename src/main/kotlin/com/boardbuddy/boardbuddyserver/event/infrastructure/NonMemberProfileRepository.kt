package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.NonMemberProfile
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.Optional

@Repository
interface NonMemberProfileRepository : JpaRepository<NonMemberProfile, Long> {
    @EntityGraph(attributePaths = ["affiliatedSchool", "convertedAccount"])
    fun findByNormalizedPhoneNumber(normalizedPhoneNumber: String): Optional<NonMemberProfile>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select profile from NonMemberProfile profile where profile.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): Optional<NonMemberProfile>
}
