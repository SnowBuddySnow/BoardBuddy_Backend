package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.OrganizerGroupInvitationStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PartyOrganizerGroupInvitationRepository extends JpaRepository<PartyOrganizerGroupInvitation, Long> {
    List<PartyOrganizerGroupInvitation> findByInvitedAccountIdAndStatusOrderByCreatedAtDesc(Long accountId, OrganizerGroupInvitationStatus status);
    List<PartyOrganizerGroupInvitation> findByPartyOrganizerGroupIdOrderByCreatedAtDesc(Long groupId);
    Optional<PartyOrganizerGroupInvitation> findByIdAndInvitedAccountId(Long invitationId, Long accountId);
    boolean existsByPartyOrganizerGroupIdAndInvitedAccountIdAndStatus(Long groupId, Long accountId, OrganizerGroupInvitationStatus status);
}
