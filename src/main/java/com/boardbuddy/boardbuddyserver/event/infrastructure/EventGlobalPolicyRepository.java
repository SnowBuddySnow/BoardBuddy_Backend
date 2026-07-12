package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventGlobalPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventGlobalPolicyRepository extends JpaRepository<EventGlobalPolicy, Long> {
}
