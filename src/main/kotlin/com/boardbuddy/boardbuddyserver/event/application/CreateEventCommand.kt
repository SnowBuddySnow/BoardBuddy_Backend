package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.event.domain.EventContactType
import java.time.LocalDateTime

data class CreateEventCommand(
    val title: String,
    val description: String?,
    val startsAt: LocalDateTime,
    val locationName: String?,
    val groupCapacity: Int?,
    val contactType: EventContactType?,
    val contactValue: String?,
    val contactNote: String?
)
