package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.event.domain.EventContactType;

import java.time.LocalDateTime;

public record CreateEventCommand(
        String title,
        String description,
        LocalDateTime startsAt,
        String locationName,
        Integer groupCapacity,
        EventContactType contactType,
        String contactValue,
        String contactNote
) {
}
