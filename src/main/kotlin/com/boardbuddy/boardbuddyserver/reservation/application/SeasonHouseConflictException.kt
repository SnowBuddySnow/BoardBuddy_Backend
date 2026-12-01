package com.boardbuddy.boardbuddyserver.reservation.application

class SeasonHouseConflictException(
    message: String,
    val code: String = "SEASON_HOUSE_CONFLICT",
    val details: Map<String, Any?> = emptyMap()
) : RuntimeException(message)
