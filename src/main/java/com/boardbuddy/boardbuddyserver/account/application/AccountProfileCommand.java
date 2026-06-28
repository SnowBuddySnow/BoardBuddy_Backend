package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;

public record AccountProfileCommand(
        AccountType userType,
        String displayName,
        String email,
        Long schoolId,
        String studentNumber,
        ProfileGender gender,
        String phoneNumber
) {
}
