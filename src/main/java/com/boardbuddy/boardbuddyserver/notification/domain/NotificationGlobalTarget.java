package com.boardbuddy.boardbuddyserver.notification.domain;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "notification_global_targets")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationGlobalTarget {
    @Id
    @Column(name = "notification_id")
    private Long notificationId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notification_id", nullable = false)
    private NotificationMessage notification;

    public NotificationGlobalTarget(NotificationMessage notification) { this.notification = notification; }
}
