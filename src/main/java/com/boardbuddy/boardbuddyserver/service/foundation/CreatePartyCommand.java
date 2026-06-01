package com.boardbuddy.boardbuddyserver.service.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.PartyJoinPolicy;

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
