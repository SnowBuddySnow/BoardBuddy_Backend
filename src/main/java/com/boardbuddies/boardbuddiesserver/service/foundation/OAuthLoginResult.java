package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;

public record OAuthLoginResult(
        Long accountId,
        AccountStatus status,
        SocialLoginProvider provider,
        String accessToken
) {
}
