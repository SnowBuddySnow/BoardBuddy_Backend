package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleIdentityTokenVerifier
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import org.springframework.stereotype.Service

@Service
class OAuthAccountService(
    private val oauthProviderClient: OAuthProviderClient,
    private val accountService: AccountService,
    private val accountDeletionService: AccountDeletionService,
    private val refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService,
    private val jwtService: FoundationJwtService,
    private val appleVerifier: AppleIdentityTokenVerifier,
    private val appleNonces: AppleSignInNonceService,
    private val appleTokens: AppleSignInTokenService,
    private val flags: FeatureFlags
) {

    fun loginWithAuthorizationCode(
        provider: SocialLoginProvider,
        code: String,
        state: String? = null,
        redirectUri: String? = null
    ): OAuthLoginResult {
        val providerAccessToken = oauthProviderClient.exchangeAuthorizationCode(provider, code, state, redirectUri)
        return login(provider, providerAccessToken)
    }

    fun login(provider: SocialLoginProvider, providerAccessToken: String): OAuthLoginResult {
        require(provider != SocialLoginProvider.APPLE) { "Sign in with Apple uses POST /api/auth/social/apple/token" }
        return loginAs(provider, oauthProviderClient.fetchUserInfo(provider, providerAccessToken))
    }

    /**
     * Sign in with Apple. The identity token must carry a nonce this server issued, which is then used
     * up, so a captured token cannot open another session. The authorization code is exchanged for the
     * refresh token that account deletion revokes, and must belong to the same Apple user.
     */
    fun loginWithApple(identityToken: String, nonce: String?, authorizationCode: String?, redirectUri: String? = null): OAuthLoginResult {
        flags.requireEnabled(ReleaseFlags.APPLE_SIGN_IN)
        val identity = appleVerifier.verifyIdentity(identityToken)
        // The nonce is spent before Apple is called, so a captured identity token cannot be used to try codes.
        appleNonces.consume(nonce, identity.nonce)
        val exchange = appleTokens.exchange(identity.audience, authorizationCode, redirectUri)
        if (exchange != null) {
            // The code must belong to the same Apple user and client as the identity token, or the stored
            // refresh token would revoke someone else's authorization.
            val confirmed = try {
                appleVerifier.verifyIdentity(exchange.idToken)
            } catch (ex: IllegalArgumentException) {
                throw IllegalArgumentException(AppleSignInTokenService.NOT_CONFIRMED, ex)
            }
            require(confirmed.user.providerUserId == identity.user.providerUserId && confirmed.audience == identity.audience) {
                AppleSignInTokenService.NOT_CONFIRMED
            }
        }
        val result = loginAs(SocialLoginProvider.APPLE, identity.user)
        exchange?.let { appleTokens.save(result.accountId!!, identity.audience, it.refreshToken) }
        return result
    }

    private fun loginAs(provider: SocialLoginProvider, userInfo: OAuthProviderUserInfo): OAuthLoginResult {
        var account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                userInfo.provider,
                userInfo.providerUserId,
                userInfo.email,
                userInfo.profileImageUrl
            )
        )
        if (account.status == AccountStatus.DELETED) {
            accountDeletionService.eraseLegacyDeletedAccount(account.id!!)
            account = accountService.registerOrFindSocialAccount(
                SocialAccountCommand(
                    userInfo.provider,
                    userInfo.providerUserId,
                    userInfo.email,
                    userInfo.profileImageUrl
                )
            )
        }

        return OAuthLoginResult(
            account.id,
            account.status,
            account.userType,
            account.universityVerificationStatus,
            provider,
            jwtService.generateAccessToken(account.id),
            refreshTokenService.issue(account.id!!),
            userInfo.signupPrefill.takeIf { account.status == AccountStatus.PENDING_PROFILE }
        )
    }
}
