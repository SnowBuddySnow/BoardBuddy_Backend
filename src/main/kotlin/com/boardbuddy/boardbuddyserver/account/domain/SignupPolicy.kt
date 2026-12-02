package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "signup_policy")
class SignupPolicy(
    @Id var id: Long = 1L,
    @Column(name = "regular_enabled", nullable = false)
    var regularEnabled: Boolean = false,
    @Column(name = "student_enabled", nullable = false)
    var studentEnabled: Boolean = true,
    @Column(name = "phone_070_enabled", nullable = false)
    var phone070Enabled: Boolean = false,
    @Version var version: Long? = null,
    @UpdateTimestamp @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
)
