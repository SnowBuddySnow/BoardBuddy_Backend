package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.NativeLoginHandoff
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface NativeLoginHandoffRepository : JpaRepository<NativeLoginHandoff, String> {
    /** Marks an unexpired, unused code as used. Returns 1 for exactly one winner, even under concurrency. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        "update NativeLoginHandoff h set h.consumedAt = :now " +
            "where h.codeHash = :codeHash and h.consumedAt is null and h.expiresAt > :now"
    )
    fun consume(@Param("codeHash") codeHash: String, @Param("now") now: LocalDateTime): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from NativeLoginHandoff h where h.expiresAt < :before")
    fun deleteExpired(@Param("before") before: LocalDateTime): Int
}
