package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.Strike;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StrikeRepository extends JpaRepository<Strike, Long> {
}
