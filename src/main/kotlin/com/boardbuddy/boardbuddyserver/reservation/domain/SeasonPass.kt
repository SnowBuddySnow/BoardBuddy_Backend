package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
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
import java.time.LocalDate
import java.time.LocalDateTime

@Entity
@Table(
    name = "member_season_passes",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_msp_membership_start", columnNames = ["membership_id", "starts_on"])
    ]
)
class SeasonPass(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membership_id", nullable = false)
    var membership: CrewMembership,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id")
    var plan: SeasonPassPlan? = null,

    @Column(nullable = false, length = 60)
    var name: String,

    @Column(name = "starts_on", nullable = false)
    var startsOn: LocalDate,

    @Column(name = "ends_on", nullable = false)
    var endsOn: LocalDate,

    @Column(name = "total_nights")
    var totalNights: Int? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "pass_type", nullable = false, length = 20)
    var passType: SeasonPassType = SeasonPassType.ALLOWANCE,

    @Column(name = "per_night_fee_krw", nullable = false)
    var perNightFeeKrw: Int = 0,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: SeasonPassStatus = SeasonPassStatus.ACTIVE,

    @Column(name = "updated_by_account_id", nullable = false)
    var updatedBy: Long,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime
)
