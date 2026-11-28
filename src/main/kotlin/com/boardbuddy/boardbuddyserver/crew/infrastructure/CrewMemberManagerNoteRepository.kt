package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.CrewMemberManagerNote
import org.springframework.data.jpa.repository.JpaRepository

interface CrewMemberManagerNoteRepository : JpaRepository<CrewMemberManagerNote, Long> {
    fun findAllByMembershipIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(membershipId: Long): List<CrewMemberManagerNote>
    fun findAllByMembershipIdInAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(membershipIds: Collection<Long>): List<CrewMemberManagerNote>
}
