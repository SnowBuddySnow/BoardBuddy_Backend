package com.boardbuddy.boardbuddyserver.notification.domain;

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "notification_crew_targets", uniqueConstraints = @UniqueConstraint(name = "uq_notification_crew_target", columnNames = {"notification_id", "crew_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationCrewTarget {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "notification_id", nullable = false) private NotificationMessage notification;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "crew_id", nullable = false) private CoreCrew crew;
    public NotificationCrewTarget(NotificationMessage notification, CoreCrew crew) { this.notification = notification; this.crew = crew; }
}
