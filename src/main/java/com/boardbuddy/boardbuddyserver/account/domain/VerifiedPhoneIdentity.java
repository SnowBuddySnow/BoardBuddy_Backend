package com.boardbuddy.boardbuddyserver.account.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "verified_phone_identities", uniqueConstraints = {
        @UniqueConstraint(name = "uq_verified_phone_account", columnNames = "account_id"),
        @UniqueConstraint(name = "uq_verified_phone_number", columnNames = "normalized_phone_number")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class VerifiedPhoneIdentity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @Column(name = "normalized_phone_number", nullable = false, length = 20)
    private String normalizedPhoneNumber;

    @Column(name = "verified_at", nullable = false)
    private LocalDateTime verifiedAt;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
