package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.Optional

interface EventOrganizerGroupInviteLinkRepository : JpaRepository<EventOrganizerGroupInviteLink, Long> {

    fun findAllByCreatedByAccountIdOrderByCreatedAtAsc(accountId: Long): List<EventOrganizerGroupInviteLink>

    fun findByEventOrganizerGroupIdOrderByCreatedAtDesc(groupId: Long): List<EventOrganizerGroupInviteLink>

    fun findByTokenHash(tokenHash: String): Optional<EventOrganizerGroupInviteLink>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select link from EventOrganizerGroupInviteLink link where link.tokenHash = :tokenHash")
    fun findByTokenHashForUpdate(@Param("tokenHash") tokenHash: String): Optional<EventOrganizerGroupInviteLink>
}
