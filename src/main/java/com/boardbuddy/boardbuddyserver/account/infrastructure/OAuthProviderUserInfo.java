package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;

public record OAuthProviderUserInfo(
        SocialLoginProvider provider,
        String providerUserId,
        String email,
        String profileImageUrl
) {
}
