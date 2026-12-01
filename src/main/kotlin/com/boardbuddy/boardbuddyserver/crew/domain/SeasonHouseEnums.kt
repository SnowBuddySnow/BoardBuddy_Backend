package com.boardbuddy.boardbuddyserver.crew.domain

enum class SeasonHouseCrewRole {
    OWNER,
    CO_HOST
}

enum class SeasonHouseCrewStatus {
    ACTIVE,
    LEFT,
    REMOVED
}

enum class SeasonHouseBadgeColor {
    BLUE,
    EMERALD,
    AMBER,
    VIOLET,
    ROSE,
    SLATE;

    companion object {
        fun nextForIndex(index: Int): SeasonHouseBadgeColor {
            val palette = entries
            return palette[Math.floorMod(index, palette.size)]
        }
    }
}
