package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;

public record SocialAccountCommand(
        SocialLoginProvider provider,
        String providerUserId,
        String email,
        String profileImageUrl
) {
}
