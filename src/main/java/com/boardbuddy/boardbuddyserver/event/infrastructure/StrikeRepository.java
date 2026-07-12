package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.Strike;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StrikeRepository extends JpaRepository<Strike, Long> {
}
