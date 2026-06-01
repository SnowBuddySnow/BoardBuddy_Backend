package com.boardbuddy.boardbuddyserver.service.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.SocialLoginProvider;

public record SocialAccountCommand(
        SocialLoginProvider provider,
        String providerUserId,
        String email,
        String profileImageUrl
) {
}
