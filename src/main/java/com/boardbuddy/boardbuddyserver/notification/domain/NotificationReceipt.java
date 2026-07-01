package com.boardbuddy.boardbuddyserver.notification.domain;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import java.time.LocalDateTime;

@Entity @Table(name = "notification_receipts") @IdClass(NotificationReceiptId.class)
@Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationReceipt {
    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "notification_id") private NotificationMessage notification;
    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "account_id") private Account account;
    @Column(name = "read_at") private LocalDateTime readAt;
    @Column(name = "dismissed_at") private LocalDateTime dismissedAt;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt;

    public NotificationReceipt(NotificationMessage notification, Account account, LocalDateTime readAt) {
        this.notification = notification; this.account = account; this.readAt = readAt;
    }
    public void markRead(LocalDateTime now) { if (readAt == null) readAt = now; }
}
