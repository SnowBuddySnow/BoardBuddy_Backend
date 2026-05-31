package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.ProfileGender;

import java.time.LocalDate;

public record AccountProfileCommand(
        String displayName,
        LocalDate birthDate,
        String schoolName,
        String studentNumber,
        ProfileGender gender,
        String phoneNumber
) {
}
