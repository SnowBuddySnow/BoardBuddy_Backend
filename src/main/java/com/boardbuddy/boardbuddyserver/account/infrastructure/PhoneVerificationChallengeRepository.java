package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationChallenge;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;

public interface PhoneVerificationChallengeRepository extends JpaRepository<PhoneVerificationChallenge, String> {
    long countByRequestedAccountIdAndCreatedAtAfter(Long accountId, LocalDateTime after);
    long countByNormalizedPhoneNumberAndCreatedAtAfter(String phoneNumber, LocalDateTime after);
}
