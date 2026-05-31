package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;

public interface OAuthProviderClient {

    OAuthProviderUserInfo fetchUserInfo(SocialLoginProvider provider, String accessToken);
}
