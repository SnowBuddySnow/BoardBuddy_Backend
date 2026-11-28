package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.NonMemberConversionToken
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.Optional

@Repository
interface NonMemberConversionTokenRepository : JpaRepository<NonMemberConversionToken, String> {
    @EntityGraph(attributePaths = ["nonMember", "nonMember.affiliatedSchool", "nonMember.convertedAccount"])
    fun findByTokenHash(tokenHash: String): Optional<NonMemberConversionToken>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = ["nonMember", "nonMember.affiliatedSchool", "nonMember.convertedAccount"])
    @Query("select t from NonMemberConversionToken t where t.tokenHash = :tokenHash")
    fun findByTokenHashForUpdate(@Param("tokenHash") tokenHash: String): Optional<NonMemberConversionToken>
}
