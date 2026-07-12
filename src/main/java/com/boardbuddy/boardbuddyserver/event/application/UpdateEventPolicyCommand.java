package com.boardbuddy.boardbuddyserver.event.application;

public record UpdateEventPolicyCommand(
        Integer defaultGroupCapacity,
        Integer maxGroupCapacity,
        Integer maxMembersPerSchoolPerGroup,
        Integer maxJoinsPerDay,
        Integer maxJoinsPerSeason,
        Integer noShowRestrictionDays,
        Integer lateCancelCutoffHours
) {
}
