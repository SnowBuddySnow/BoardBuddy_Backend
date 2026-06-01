package com.boardbuddy.boardbuddyserver.service.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.SocialLoginProvider;

public interface OAuthProviderClient {

    OAuthProviderUserInfo fetchUserInfo(SocialLoginProvider provider, String accessToken);
}
