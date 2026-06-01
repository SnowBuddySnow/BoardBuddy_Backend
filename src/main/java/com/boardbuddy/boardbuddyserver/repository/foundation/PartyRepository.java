package com.boardbuddy.boardbuddyserver.repository.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.Party;
import com.boardbuddy.boardbuddyserver.domain.foundation.PartyStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PartyRepository extends JpaRepository<Party, Long> {

    @EntityGraph(attributePaths = "hostAccount")
    List<Party> findByStatusOrderByStartsAtAsc(PartyStatus status);

    @EntityGraph(attributePaths = "hostAccount")
    Optional<Party> findWithHostAccountById(Long id);
}
