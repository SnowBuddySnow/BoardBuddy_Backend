package com.boardbuddy.boardbuddyserver.notification.domain;

import lombok.*;
import java.io.Serializable;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @EqualsAndHashCode
public class NotificationReceiptId implements Serializable {
    private Long notification;
    private Long account;
}
