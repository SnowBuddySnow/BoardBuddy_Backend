package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.event.domain.EventContactType;

public record EventContactView(
        EventContactType type,
        String value,
        String note
) {
}
