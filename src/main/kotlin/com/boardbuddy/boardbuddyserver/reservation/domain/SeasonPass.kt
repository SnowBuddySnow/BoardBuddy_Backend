package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import jakarta.persistence.*
import java.time.LocalDate
import java.time.LocalDateTime

@Entity
@Table(name = "season_passes", uniqueConstraints = [UniqueConstraint(name = "uq_season_pass_membership_start", columnNames = ["membership_id", "starts_on"])])
class SeasonPass(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "membership_id", nullable = false) var membership: CrewMembership,
    @Column(nullable = false, length = 60) var name: String,
    @Column(name = "starts_on", nullable = false) var startsOn: LocalDate,
    @Column(name = "ends_on", nullable = false) var endsOn: LocalDate,
    @Column(name = "total_nights") var totalNights: Int? = null,
    @Column(name = "updated_by", nullable = false) var updatedBy: Long,
    @Column(name = "updated_at", nullable = false) var updatedAt: LocalDateTime
)
