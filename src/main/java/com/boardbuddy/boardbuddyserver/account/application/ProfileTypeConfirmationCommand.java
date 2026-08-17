package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.AccountType;

public record ProfileTypeConfirmationCommand(
        AccountType userType,
        Long schoolId,
        String studentNumber
) {
}
