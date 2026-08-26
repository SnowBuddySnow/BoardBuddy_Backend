package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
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
    name = "school_aliases",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_school_aliases_school_normalized",
            columnNames = ["school_id", "normalized_alias"]
        )
    ]
)
class SchoolAlias(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "school_id", nullable = false)
    var school: School,

    @Column(nullable = false, length = 150)
    var alias: String,

    @Column(name = "normalized_alias", nullable = false, length = 150)
    var normalizedAlias: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "alias_type", nullable = false, length = 30)
    var aliasType: SchoolAliasType = SchoolAliasType.SEARCH,

    @Column(length = 20)
    var locale: String? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
)
