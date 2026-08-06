package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EventOrganizerGroupInviteLinkRepository
        extends JpaRepository<EventOrganizerGroupInviteLink, Long> {

    List<EventOrganizerGroupInviteLink> findByEventOrganizerGroupIdOrderByCreatedAtDesc(Long groupId);

    Optional<EventOrganizerGroupInviteLink> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select link from EventOrganizerGroupInviteLink link where link.tokenHash = :tokenHash")
    Optional<EventOrganizerGroupInviteLink> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);
}
