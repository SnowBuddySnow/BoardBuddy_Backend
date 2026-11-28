package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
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
import java.time.LocalDate
import java.time.LocalDateTime

@Entity
@Table(
    name = "season_pass_plans",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_pass_plan_crew_name_start", columnNames = ["crew_id", "name", "starts_on"])
    ]
)
class SeasonPassPlan(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    var crew: CoreCrew,

    @Column(nullable = false, length = 60)
    var name: String,

    @Column(name = "starts_on", nullable = false)
    var startsOn: LocalDate,

    @Column(name = "ends_on", nullable = false)
    var endsOn: LocalDate,

    @Column(name = "total_nights")
    var totalNights: Int? = null,

    @Column(name = "pass_fee_krw", nullable = false)
    var passFeeKrw: Int = 0,

    @Column(name = "per_night_fee_krw", nullable = false)
    var perNightFeeKrw: Int = 0,

    @Column(name = "is_active", nullable = false)
    var active: Boolean = true,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
)
