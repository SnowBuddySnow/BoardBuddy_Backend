package com.boardbuddy.boardbuddyserver.event.application

data class UpdateEventPolicyCommand(
    val defaultGroupCapacity: Int?,
    val maxGroupCapacity: Int?,
    val maxMembersPerSchoolPerGroup: Int?,
    val maxJoinsPerDay: Int?,
    val maxJoinsPerSeason: Int?,
    val noShowRestrictionDays: Int?,
    val lateCancelCutoffHours: Int?
)
