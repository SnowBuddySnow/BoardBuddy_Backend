package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerGroupInvitationStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface EventOrganizerGroupInvitationRepository : JpaRepository<EventOrganizerGroupInvitation, Long> {
    fun findAllByInvitedAccountIdOrderByCreatedAtAsc(accountId: Long): List<EventOrganizerGroupInvitation>
    fun findByInvitedAccountIdAndStatusOrderByCreatedAtDesc(
        accountId: Long,
        status: OrganizerGroupInvitationStatus
    ): List<EventOrganizerGroupInvitation>

    fun findByEventOrganizerGroupIdOrderByCreatedAtDesc(groupId: Long): List<EventOrganizerGroupInvitation>
    fun findByIdAndInvitedAccountId(invitationId: Long, accountId: Long): Optional<EventOrganizerGroupInvitation>
    fun existsByEventOrganizerGroupIdAndInvitedAccountIdAndStatus(
        groupId: Long,
        accountId: Long,
        status: OrganizerGroupInvitationStatus
    ): Boolean
}
