package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;

import java.time.LocalDate;

public record AccountProfileCommand(
        AccountType userType,
        String displayName,
        LocalDate birthDate,
        Long schoolId,
        String studentNumber,
        ProfileGender gender,
        String phoneNumber
) {
}
