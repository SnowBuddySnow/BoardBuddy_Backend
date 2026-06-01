package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.party.domain.PartyJoinPolicy;

import java.time.LocalDateTime;

public record CreatePartyCommand(
        String title,
        String description,
        LocalDateTime startsAt,
        String locationName,
        Integer capacity,
        PartyJoinPolicy joinPolicy
) {
}
