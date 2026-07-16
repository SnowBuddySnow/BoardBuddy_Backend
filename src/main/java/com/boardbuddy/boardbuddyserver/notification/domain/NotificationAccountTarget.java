package com.boardbuddy.boardbuddyserver.notification.domain;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "notification_account_targets", uniqueConstraints = @UniqueConstraint(name = "uq_notification_account_target", columnNames = {"notification_id", "account_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationAccountTarget {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "notification_id", nullable = false) private NotificationMessage notification;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id", nullable = false) private Account account;
    public NotificationAccountTarget(NotificationMessage notification, Account account) { this.notification = notification; this.account = account; }
}
