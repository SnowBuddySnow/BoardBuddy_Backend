package com.boardbuddy.boardbuddyserver.party.application;

public record UpdatePartyPolicyCommand(
        Integer defaultGroupCapacity,
        Integer maxGroupCapacity,
        Integer maxMembersPerSchoolPerGroup,
        Integer maxJoinsPerDay,
        Integer maxJoinsPerSeason,
        Integer noShowRestrictionDays,
        Integer lateCancelCutoffHours
) {
}
