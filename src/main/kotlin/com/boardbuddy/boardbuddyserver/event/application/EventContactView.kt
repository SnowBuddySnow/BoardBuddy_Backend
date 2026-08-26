package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.event.domain.EventContactType

data class EventContactView(
    val type: EventContactType,
    val value: String,
    val note: String?
)
