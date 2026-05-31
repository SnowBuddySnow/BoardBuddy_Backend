package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OAuthAccountService {

    private final OAuthProviderClient oauthProviderClient;
    private final AccountService accountService;
    private final FoundationJwtService jwtService;

    @Transactional
    public OAuthLoginResult login(SocialLoginProvider provider, String providerAccessToken) {
        OAuthProviderUserInfo userInfo = oauthProviderClient.fetchUserInfo(provider, providerAccessToken);
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                userInfo.provider(),
                userInfo.providerUserId(),
                userInfo.email(),
                userInfo.profileImageUrl()
        ));

        return new OAuthLoginResult(
                account.getId(),
                account.getStatus(),
                provider,
                jwtService.generateAccessToken(account.getId())
        );
    }
}
