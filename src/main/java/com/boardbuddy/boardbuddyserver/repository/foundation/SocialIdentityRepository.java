package com.boardbuddy.boardbuddyserver.repository.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.SocialIdentity;
import com.boardbuddy.boardbuddyserver.domain.foundation.SocialLoginProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SocialIdentityRepository extends JpaRepository<SocialIdentity, Long> {

    Optional<SocialIdentity> findByProviderAndProviderUserId(SocialLoginProvider provider, String providerUserId);
}
