package com.boardbuddy.boardbuddyserver.service.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.ProfileGender;

import java.time.LocalDate;

public record AccountProfileCommand(
        String displayName,
        LocalDate birthDate,
        Long schoolId,
        String studentNumber,
        ProfileGender gender,
        String phoneNumber
) {
}
