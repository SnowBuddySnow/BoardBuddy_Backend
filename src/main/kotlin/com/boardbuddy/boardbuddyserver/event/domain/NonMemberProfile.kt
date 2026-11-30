package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "non_member_profiles")
class NonMemberProfile(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(name = "normalized_phone_number", length = 20)
    var normalizedPhoneNumber: String? = null,

    @Column(name = "phone_fingerprint", length = 64)
    var phoneFingerprint: String? = null,

    @Column(name = "phone_last_digits", length = 4)
    var phoneLastDigits: String? = null,

    @Column(name = "phone_verified_at")
    var phoneVerifiedAt: LocalDateTime? = null,

    @Column(length = 100)
    var name: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "affiliated_school_id")
    var affiliatedSchool: School? = null,

    @Column(name = "affiliated_school_name", length = 120)
    var affiliatedSchoolName: String? = null,

    @Column(name = "affiliated_crew_name", length = 120)
    var affiliatedCrewName: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "converted_account_id")
    var convertedAccount: Account? = null,

    @Column(name = "converted_at")
    var convertedAt: LocalDateTime? = null,

    @Column(name = "redacted_at")
    var redactedAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun maskedPhone(): String? = phoneLastDigits?.let { "010-****-$it" }

    override fun publicCodePrefix(): String = "NM"
}
