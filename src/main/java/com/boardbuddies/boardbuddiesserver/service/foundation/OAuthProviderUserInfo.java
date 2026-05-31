package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;

public record OAuthProviderUserInfo(
        SocialLoginProvider provider,
        String providerUserId,
        String email,
        String profileImageUrl
) {
}
