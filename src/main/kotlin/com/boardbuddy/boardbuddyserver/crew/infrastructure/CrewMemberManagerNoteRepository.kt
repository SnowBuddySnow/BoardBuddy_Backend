package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.CrewMemberManagerNote
import org.springframework.data.jpa.repository.JpaRepository

interface CrewMemberManagerNoteRepository : JpaRepository<CrewMemberManagerNote, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select n from CrewMemberManagerNote n where n.id = :id")
    fun findForUpdate(id: Long): java.util.Optional<CrewMemberManagerNote>
    fun findAllByMembershipIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(membershipId: Long): List<CrewMemberManagerNote>
    fun findAllByMembershipIdInAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(membershipIds: Collection<Long>): List<CrewMemberManagerNote>
}
