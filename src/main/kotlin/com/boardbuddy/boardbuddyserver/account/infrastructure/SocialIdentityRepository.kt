package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.Optional

interface SocialIdentityRepository : JpaRepository<SocialIdentity, Long> {
    fun findByProviderAndProviderUserId(provider: SocialLoginProvider, providerUserId: String): Optional<SocialIdentity>

    @Query(
        """
            select identity.account from SocialIdentity identity
            where identity.provider = :provider and identity.providerUserId = :providerUserId
            """
    )
    fun findAccountByProviderAndProviderUserId(
        @Param("provider") provider: SocialLoginProvider,
        @Param("providerUserId") providerUserId: String
    ): Optional<Account>

    fun findAllByAccountId(accountId: Long): List<SocialIdentity>
    fun deleteAllByAccountId(accountId: Long)
    fun existsByAccountIdAndProvider(accountId: Long, provider: SocialLoginProvider): Boolean
}
