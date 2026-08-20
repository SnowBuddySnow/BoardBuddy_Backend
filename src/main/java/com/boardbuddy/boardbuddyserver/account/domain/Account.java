package com.boardbuddy.boardbuddyserver.account.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "accounts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Account extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private AccountStatus status = AccountStatus.PENDING_PROFILE;

    @Enumerated(EnumType.STRING)
    @Column(name = "user_type", nullable = false, length = 20)
    @Builder.Default
    private AccountType userType = AccountType.GENERAL;

    @Enumerated(EnumType.STRING)
    @Column(name = "university_verification_status", nullable = false, length = 30)
    @Builder.Default
    private UniversityVerificationStatus universityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED;

    @Column(name = "is_platform_admin", nullable = false)
    @Builder.Default
    private boolean isPlatformAdmin = false;

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public void activate() {
        this.status = AccountStatus.ACTIVE;
    }

    public void setUserType(AccountType userType) {
        this.userType = userType == null ? AccountType.GENERAL : userType;
    }

    public void markUniversityVerificationPending() {
        this.universityVerificationStatus = UniversityVerificationStatus.PENDING;
    }

    public void markUniversityVerified() {
        this.universityVerificationStatus = UniversityVerificationStatus.VERIFIED;
    }

    public void clearUniversityVerification() {
        this.universityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED;
    }

    public boolean isActive() {
        return this.status == AccountStatus.ACTIVE;
    }

    public void setPlatformAdmin(boolean platformAdmin) {
        this.isPlatformAdmin = platformAdmin;
    }

    public void delete() {
        this.status = AccountStatus.DELETED;
    }

    @Override
    protected String publicCodePrefix() {
        return "US";
    }
}
