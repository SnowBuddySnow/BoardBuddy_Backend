package com.boardbuddy.boardbuddyserver.account.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "accounts")
class Account(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: AccountStatus = AccountStatus.PENDING_PROFILE,

    @Enumerated(EnumType.STRING)
    @Column(name = "user_type", nullable = false, length = 20)
    var userType: AccountType = AccountType.GENERAL,

    @Enumerated(EnumType.STRING)
    @Column(name = "university_verification_status", nullable = false, length = 30)
    var universityVerificationStatus: UniversityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED,

    @Column(name = "is_platform_admin", nullable = false)
    var isPlatformAdmin: Boolean = false,

    @Version
    @Column(nullable = false)
    var version: Long? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun activate() {
        this.status = AccountStatus.ACTIVE
    }

    fun markUniversityVerificationPending() {
        this.universityVerificationStatus = UniversityVerificationStatus.PENDING
    }

    fun markUniversityVerified() {
        this.universityVerificationStatus = UniversityVerificationStatus.VERIFIED
    }

    fun clearUniversityVerification() {
        this.universityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED
    }

    fun isActive(): Boolean {
        return this.status == AccountStatus.ACTIVE
    }

    fun delete() {
        this.status = AccountStatus.DELETED
    }

    fun recover(profileCompleted: Boolean) {
        if (this.status != AccountStatus.DELETED) {
            throw IllegalStateException("Only deleted accounts can be recovered")
        }
        this.status = if (profileCompleted) AccountStatus.ACTIVE else AccountStatus.PENDING_PROFILE
    }

    override fun publicCodePrefix(): String {
        return "US"
    }
}
