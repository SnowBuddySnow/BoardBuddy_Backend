package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Party;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PartyRepository extends JpaRepository<Party, Long> {

    List<Party> findByStatusOrderByStartsAtAsc(PartyStatus status);
}
