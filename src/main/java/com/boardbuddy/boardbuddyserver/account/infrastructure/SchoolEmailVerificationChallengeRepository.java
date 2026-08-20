package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Optional;

public interface SchoolEmailVerificationChallengeRepository
        extends JpaRepository<SchoolEmailVerificationChallenge, String> {
    Optional<SchoolEmailVerificationChallenge> findByTokenHash(String tokenHash);
    long countByAccountIdAndCreatedAtAfter(Long accountId, LocalDateTime after);
    Optional<SchoolEmailVerificationChallenge> findFirstByAccountIdOrderByCreatedAtDesc(Long accountId);
}
