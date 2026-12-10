package com.boardbuddy.boardbuddyserver.featureflag

import jakarta.persistence.*
import java.time.Instant

// These mappings let Hibernate validate both Atlas-owned tables. All writes go through FlagStore.
@Entity
@Table(name = "feature_flags")
class FlagEntity(
    @Id @Column(name = "flag_key", length = 64) var key: String = "",
    @Column(nullable = false) var enabled: Boolean = false,
    @Column(name = "created_at", nullable = false) var createdAt: Instant = Instant.EPOCH,
    @Column(name = "updated_at", nullable = false) var updatedAt: Instant = Instant.EPOCH
)

@Entity
@Table(name = "feature_flag_audit_logs")
class FlagAuditEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "flag_key", nullable = false, length = 64) var key: String = "",
    @Column(name = "previous_enabled", nullable = false) var previousEnabled: Boolean = false,
    @Column(name = "new_enabled", nullable = false) var newEnabled: Boolean = true,
    @Column(name = "changed_by", nullable = false) var changedBy: Long = 0,
    @Column(nullable = false, length = 500) var reason: String = "",
    @Column(name = "recorded_at", nullable = false) var recordedAt: Instant = Instant.EPOCH
)
