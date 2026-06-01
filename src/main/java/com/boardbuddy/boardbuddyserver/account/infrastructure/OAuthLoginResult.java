package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;

public record OAuthLoginResult(
        Long accountId,
        AccountStatus status,
        SocialLoginProvider provider,
        String accessToken
) {
}
