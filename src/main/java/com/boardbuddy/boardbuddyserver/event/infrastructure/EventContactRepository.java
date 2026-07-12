package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventContact;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EventContactRepository extends JpaRepository<EventContact, Long> {

    Optional<EventContact> findByEvent(Event event);
}
