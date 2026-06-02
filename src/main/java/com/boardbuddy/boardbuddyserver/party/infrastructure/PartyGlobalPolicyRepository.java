package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyGlobalPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PartyGlobalPolicyRepository extends JpaRepository<PartyGlobalPolicy, Long> {
}
