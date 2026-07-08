package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.boardbuddy.boardbuddyserver.account.domain.Account;

import java.util.Optional;
import java.util.List;

public interface SocialIdentityRepository extends JpaRepository<SocialIdentity, Long> {

    Optional<SocialIdentity> findByProviderAndProviderUserId(SocialLoginProvider provider, String providerUserId);

    @Query("select identity.account from SocialIdentity identity "
            + "where identity.provider = :provider and identity.providerUserId = :providerUserId")
    Optional<Account> findAccountByProviderAndProviderUserId(
            @Param("provider") SocialLoginProvider provider,
            @Param("providerUserId") String providerUserId);
    List<SocialIdentity> findAllByAccountId(Long accountId);
    boolean existsByAccountIdAndProvider(Long accountId, SocialLoginProvider provider);
}
