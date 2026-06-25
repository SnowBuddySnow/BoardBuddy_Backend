package com.boardbuddy.boardbuddyserver.account.application;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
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
                account.getUserType(),
                account.getUniversityVerificationStatus(),
                provider,
                jwtService.generateAccessToken(account.getId())
        );
    }
}
