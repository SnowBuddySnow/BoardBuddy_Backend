package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import java.util.Optional

@Repository
interface EventOrganizerGroupMembershipRepository : JpaRepository<EventOrganizerGroupMembership, Long> {
    fun findByAccountId(accountId: Long): List<EventOrganizerGroupMembership>
    fun findByEventOrganizerGroupIdAndAccountId(groupId: Long, accountId: Long): Optional<EventOrganizerGroupMembership>
    fun findByEventOrganizerGroupId(groupId: Long): List<EventOrganizerGroupMembership>
    fun existsByEventOrganizerGroupIdAndAccountId(groupId: Long, accountId: Long): Boolean
    fun existsByEventOrganizerGroupIdAndAccountIdAndRoleIn(
        groupId: Long,
        accountId: Long,
        roles: Collection<EventOrganizerGroupRole>
    ): Boolean

    fun existsByEventOrganizerGroupIdAndCrewId(groupId: Long, crewId: Long): Boolean
}
