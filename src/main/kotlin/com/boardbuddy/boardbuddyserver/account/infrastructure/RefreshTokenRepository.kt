package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.RefreshSession
import com.boardbuddy.boardbuddyserver.account.domain.RefreshToken
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.Optional

interface RefreshSessionRepository : JpaRepository<RefreshSession, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select session from RefreshSession session where session.id = :id")
    fun findForUpdate(@Param("id") id: String): Optional<RefreshSession>

    fun findAllByAccountId(accountId: Long): List<RefreshSession>
}

interface RefreshTokenRepository : JpaRepository<RefreshToken, String> {
    @Query("select token.session.id from RefreshToken token where token.tokenHash = :hash")
    fun sessionIdForHash(@Param("hash") hash: String): Optional<String>

    fun deleteAllBySessionIdIn(sessionIds: Collection<String>)
}
