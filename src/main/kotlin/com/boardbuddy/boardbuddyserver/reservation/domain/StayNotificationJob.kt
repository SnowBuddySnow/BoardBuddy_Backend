package com.boardbuddy.boardbuddyserver.reservation.domain

import jakarta.persistence.*
import java.time.LocalDateTime

@Entity
@Table(name = "stay_notification_jobs", uniqueConstraints = [UniqueConstraint(name = "uq_stay_job_reservation_type", columnNames = ["reservation_id", "type"])])
class StayNotificationJob(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "reservation_id", nullable = false) var reservation: ReservationBooking,
    @Column(nullable = false, length = 30) var type: String,
    @Column(name = "due_at", nullable = false) var dueAt: LocalDateTime,
    @Column(nullable = false) var attempts: Int = 0,
    @Column(name = "processed_at") var processedAt: LocalDateTime? = null
)
