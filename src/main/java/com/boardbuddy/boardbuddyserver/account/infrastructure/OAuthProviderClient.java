package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;

public interface OAuthProviderClient {

    OAuthProviderUserInfo fetchUserInfo(SocialLoginProvider provider, String accessToken);
}
