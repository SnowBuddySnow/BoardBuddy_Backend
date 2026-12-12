package com.boardbuddy.boardbuddyserver.reservation.domain

import jakarta.persistence.*
import java.time.LocalDate
import java.time.LocalDateTime

@Entity
@Table(name = "cleaning_draws", uniqueConstraints = [UniqueConstraint(name = "uq_cleaning_draw_request", columnNames = ["crew_id", "request_key"])])
class CleaningDraw(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "crew_id", nullable = false) var crewId: Long,
    @Column(name = "stay_date", nullable = false) var stayDate: LocalDate,
    @Column(name = "request_key", nullable = false, length = 64) var requestKey: String,
    @Column(name = "candidate_account_ids", nullable = false, columnDefinition = "TEXT") var candidateAccountIds: String,
    @Column(name = "winner_account_ids", nullable = false, columnDefinition = "TEXT") var winnerAccountIds: String,
    @Column(name = "created_by_account_id", nullable = false) var createdByAccountId: Long,
    @Column(name = "created_at", nullable = false) var createdAt: LocalDateTime,
    @Column(name = "previous_draw_id") var previousDrawId: Long? = null,
    @Column(name = "confirmed_at") var confirmedAt: LocalDateTime? = null,
    @Column(name = "redraw_reason", length = 300) var redrawReason: String? = null
)
