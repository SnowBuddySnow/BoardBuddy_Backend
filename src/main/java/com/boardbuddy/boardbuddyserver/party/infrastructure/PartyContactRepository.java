package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyContact;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PartyContactRepository extends JpaRepository<PartyContact, Long> {

    Optional<PartyContact> findByEvent(PartyEvent event);
}
