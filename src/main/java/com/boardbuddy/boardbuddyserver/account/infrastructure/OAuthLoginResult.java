package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;

public record OAuthLoginResult(
        Long accountId,
        AccountStatus status,
        AccountType userType,
        UniversityVerificationStatus universityVerificationStatus,
        SocialLoginProvider provider,
        String accessToken,
        String refreshToken
) {
}
