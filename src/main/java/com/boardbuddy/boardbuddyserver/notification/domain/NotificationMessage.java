package com.boardbuddy.boardbuddyserver.notification.domain;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(name = "notification_messages")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class NotificationMessage {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, length = 60) private String type;
    @Enumerated(EnumType.STRING) @Column(name = "audience_type", nullable = false, length = 20) private NotificationAudienceType audienceType;
    @Column(name = "audience_id") private Long audienceId;
    @Enumerated(EnumType.STRING) @Column(name = "sender_type", nullable = false, length = 20) private NotificationSenderType senderType;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "sender_account_id") private Account senderAccount;
    @Column(nullable = false, length = 120) private String title;
    @Column(nullable = false, length = 1000) private String body;
    @Column(name = "action_url", length = 500) private String actionUrl;
    @Column(name = "published_at", nullable = false) private LocalDateTime publishedAt;
    @Column(name = "expires_at") private LocalDateTime expiresAt;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "notification_message_channels", joinColumns = @JoinColumn(name = "notification_id"))
    @Enumerated(EnumType.STRING) @Column(name = "channel", nullable = false, length = 20)
    @Builder.Default private Set<NotificationChannel> channels = new LinkedHashSet<>();
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt;
}
