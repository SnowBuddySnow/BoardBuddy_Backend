package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface VerifiedPhoneIdentityRepository extends JpaRepository<VerifiedPhoneIdentity, Long> {
    Optional<VerifiedPhoneIdentity> findByAccountId(Long accountId);
    Optional<VerifiedPhoneIdentity> findByNormalizedPhoneNumber(String normalizedPhoneNumber);
}
