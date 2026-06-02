package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.party.domain.PartyContactType;

public record PartyContactView(
        PartyContactType type,
        String value,
        String note
) {
}
