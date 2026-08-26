package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(
    name = "school_external_identifiers",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_school_external_identifiers_authority_id",
            columnNames = ["authority", "external_id"]
        ),
        UniqueConstraint(
            name = "uq_school_external_identifiers_school_authority",
            columnNames = ["school_id", "authority"]
        )
    ]
)
class SchoolExternalIdentifier(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "school_id", nullable = false)
    var school: School,

    @Column(nullable = false, length = 50)
    var authority: String,

    @Column(name = "external_id", nullable = false, length = 100)
    var externalId: String,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
)
