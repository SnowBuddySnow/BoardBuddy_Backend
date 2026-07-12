package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.OrganizerGroupInvitationStatus;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EventOrganizerGroupInvitationRepository extends JpaRepository<EventOrganizerGroupInvitation, Long> {
    List<EventOrganizerGroupInvitation> findByInvitedAccountIdAndStatusOrderByCreatedAtDesc(Long accountId, OrganizerGroupInvitationStatus status);
    List<EventOrganizerGroupInvitation> findByEventOrganizerGroupIdOrderByCreatedAtDesc(Long groupId);
    Optional<EventOrganizerGroupInvitation> findByIdAndInvitedAccountId(Long invitationId, Long accountId);
    boolean existsByEventOrganizerGroupIdAndInvitedAccountIdAndStatus(Long groupId, Long accountId, OrganizerGroupInvitationStatus status);
}
