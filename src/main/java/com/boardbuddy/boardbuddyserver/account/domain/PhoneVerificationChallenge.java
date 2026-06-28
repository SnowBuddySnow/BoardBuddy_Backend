package com.boardbuddy.boardbuddyserver.account.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "phone_verification_challenges")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PhoneVerificationChallenge {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "requested_account_id", nullable = false)
    private Long requestedAccountId;

    @Column(name = "normalized_phone_number", nullable = false, length = 20)
    private String normalizedPhoneNumber;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Builder.Default
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts = 0;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    @Column(name = "consumed_at")
    private LocalDateTime consumedAt;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    public void recordFailedAttempt() { failedAttempts++; }
    public void markVerified(LocalDateTime now) { verifiedAt = now; }
    public void markConsumed(LocalDateTime now) { consumedAt = now; }
}
