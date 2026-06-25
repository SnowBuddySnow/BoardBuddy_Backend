package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.party.domain.PartyContactType;

import java.time.LocalDateTime;

public record CreatePartyEventCommand(
        String title,
        String description,
        LocalDateTime startsAt,
        String locationName,
        Integer groupCapacity,
        PartyContactType contactType,
        String contactValue,
        String contactNote
) {
}
