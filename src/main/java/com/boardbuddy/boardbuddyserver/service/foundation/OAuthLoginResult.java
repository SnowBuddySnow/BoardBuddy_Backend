package com.boardbuddy.boardbuddyserver.service.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.AccountStatus;
import com.boardbuddy.boardbuddyserver.domain.foundation.SocialLoginProvider;

public record OAuthLoginResult(
        Long accountId,
        AccountStatus status,
        SocialLoginProvider provider,
        String accessToken
) {
}
