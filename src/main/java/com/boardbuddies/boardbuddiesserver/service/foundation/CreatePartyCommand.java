package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyJoinPolicy;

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
