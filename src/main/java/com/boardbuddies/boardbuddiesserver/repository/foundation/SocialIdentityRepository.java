package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialIdentity;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SocialIdentityRepository extends JpaRepository<SocialIdentity, Long> {

    Optional<SocialIdentity> findByProviderAndProviderUserId(SocialLoginProvider provider, String providerUserId);
}
