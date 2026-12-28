package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.MapsId
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.DynamicUpdate
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

// Update only what changed: a slow request (a school e-mail being sent) must not write back the
// phone-sharing consent it read before the member withdrew it.
@Entity
@DynamicUpdate
@Table(
    name = "account_profiles",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_account_profiles_school_student",
            columnNames = ["school_id", "student_number"]
        )
    ]
)
class AccountProfile(
    @Id
    @Column(name = "account_id")
    var accountId: Long? = null,

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    var account: Account,

    @Column(name = "display_name", nullable = false, length = 50)
    var displayName: String,

    @Column(length = 150)
    var email: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "school_id")
    var school: School? = null,

    @Column(name = "student_number", length = 30)
    var studentNumber: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var gender: ProfileGender,

    /** 항상 동의: the member shares their phone number with their crew's managers until they change it. */
    @Column(name = "phone_sharing_always", nullable = false)
    var phoneSharingAlways: Boolean = false,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) {

    fun confirmStudentIdentity(realName: String, school: School, studentNumber: String) {
        this.displayName = realName
        this.school = school
        this.studentNumber = studentNumber
    }

    fun clearStudentIdentity() {
        this.school = null
        this.studentNumber = null
    }

    fun updateEmail(email: String?) {
        this.email = email
    }
}
