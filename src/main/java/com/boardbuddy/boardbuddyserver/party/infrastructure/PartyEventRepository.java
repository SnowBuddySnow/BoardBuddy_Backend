package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PartyEventRepository extends JpaRepository<PartyEvent, Long> {
    List<PartyEvent> findByStatus(PartyStatus status);
    List<PartyEvent> findByOrganizerGroupId(Long organizerGroupId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select party from PartyEvent party where party.id = :partyId")
    Optional<PartyEvent> findByIdForUpdate(@Param("partyId") Long partyId);
}
