package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;

public record PhoneVerificationResult(
        PhoneVerificationResolution resolution,
        Long accountId,
        AccountStatus status,
        AccountType userType,
        String accessToken,
        String refreshToken
) { }
