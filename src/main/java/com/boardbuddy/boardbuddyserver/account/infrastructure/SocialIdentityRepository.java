package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;

public interface SocialIdentityRepository extends JpaRepository<SocialIdentity, Long> {

    Optional<SocialIdentity> findByProviderAndProviderUserId(SocialLoginProvider provider, String providerUserId);
    List<SocialIdentity> findAllByAccountId(Long accountId);
    boolean existsByAccountIdAndProvider(Long accountId, SocialLoginProvider provider);
}
