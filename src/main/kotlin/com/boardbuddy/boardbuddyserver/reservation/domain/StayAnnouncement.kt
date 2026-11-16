package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import jakarta.persistence.*
import java.time.LocalDate

@Entity
@Table(name = "stay_announcements", uniqueConstraints = [UniqueConstraint(name = "uq_stay_announcement_request", columnNames = ["crew_id", "request_key"]), UniqueConstraint(name = "uq_stay_announcement_notification", columnNames = ["notification_id"])])
class StayAnnouncement(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "crew_id", nullable = false) var crewId: Long,
    @Column(name = "stay_date", nullable = false) var stayDate: LocalDate,
    @Column(name = "request_key", nullable = false, length = 80) var requestKey: String,
    @OneToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "notification_id", nullable = false) var notification: NotificationMessage
)
