package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.AccountType;

public record ProfileTypeConfirmationCommand(
        AccountType userType,
        String displayName,
        Long schoolId,
        String studentNumber
) {
}
