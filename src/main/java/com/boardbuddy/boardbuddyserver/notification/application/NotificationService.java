package com.boardbuddy.boardbuddyserver.notification.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.*;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.notification.domain.*;
import com.boardbuddy.boardbuddyserver.notification.infrastructure.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service @RequiredArgsConstructor
public class NotificationService {
    private final NotificationMessageRepository messages;
    private final NotificationReceiptRepository receipts;
    private final AccountRepository accounts;
    private final CrewMembershipRepository memberships;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Feed feed(Long accountId, int limit) {
        List<Long> crewIds = memberships.findAllByAccount_IdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
                .stream().map(m -> m.getCrew().getId()).toList();
        if (crewIds.isEmpty()) crewIds = List.of(-1L);
        List<NotificationMessage> visible = messages.findVisible(accountId, crewIds, LocalDateTime.now(clock), PageRequest.of(0, Math.min(Math.max(limit, 1), 100)));
        Map<Long, NotificationReceipt> receiptMap = receipts.findAllByAccount_IdAndNotification_IdIn(accountId, visible.stream().map(NotificationMessage::getId).toList())
                .stream().collect(Collectors.toMap(r -> r.getNotification().getId(), Function.identity()));
        List<Item> items = visible.stream().map(n -> Item.from(n, receiptMap.get(n.getId()))).toList();
        return new Feed(items, (int) items.stream().filter(i -> !i.read()).count());
    }

    @Transactional
    public void markRead(Long accountId, Long notificationId) {
        NotificationMessage message = messages.findById(notificationId).orElseThrow(() -> new ResourceNotFoundException("Notification not found"));
        if (!isVisible(accountId, message)) throw new ForbiddenException("Notification is not visible to this account");
        Account account = accounts.findById(accountId).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        receipts.findByAccount_IdAndNotification_Id(accountId, notificationId)
                .ifPresentOrElse(r -> r.markRead(LocalDateTime.now(clock)), () -> receipts.save(new NotificationReceipt(message, account, LocalDateTime.now(clock))));
    }

    @Transactional
    public Item createGlobal(Long senderId, CreateCommand command) {
        Account sender = requireAccount(senderId);
        if (!sender.isPlatformAdmin()) throw new ForbiddenException("Platform administrator access is required");
        return Item.from(save(command, NotificationAudienceType.GLOBAL, null, NotificationSenderType.DEVELOPER, sender), null);
    }

    @Transactional
    public List<Item> createManager(Long senderId, Long crewId, ManagerCreateCommand command) {
        Account sender = requireAccount(senderId);
        CrewMembership manager = memberships.findAllByAccount_IdAndStatus(senderId, CrewMembershipStatus.ACTIVE).stream()
                .filter(m -> m.getCrew().getId().equals(crewId) && Set.of(CrewRole.MANAGER, CrewRole.PRESIDENT, CrewRole.DEV).contains(m.getRole()))
                .findFirst().orElseThrow(() -> new ForbiddenException("Active crew manager access is required"));
        if (command.audienceType() == NotificationAudienceType.CREW) {
            return List.of(Item.from(save(command.message(), NotificationAudienceType.CREW, crewId, NotificationSenderType.MANAGER, sender), null));
        }
        if (command.audienceType() != NotificationAudienceType.ACCOUNT || command.accountIds() == null || command.accountIds().isEmpty())
            throw new IllegalArgumentException("ACCOUNT notifications require at least one accountId");
        Set<Long> requested = new LinkedHashSet<>(command.accountIds());
        Set<Long> members = memberships.findAllByCrew_IdAndAccount_IdInAndStatus(crewId, requested, CrewMembershipStatus.ACTIVE)
                .stream().map(m -> m.getAccount().getId()).collect(Collectors.toSet());
        if (!members.equals(requested)) throw new ForbiddenException("Every recipient must be an active member of the managed crew");
        return requested.stream().map(id -> Item.from(save(command.message(), NotificationAudienceType.ACCOUNT, id, NotificationSenderType.MANAGER, manager.getAccount()), null)).toList();
    }

    private NotificationMessage save(CreateCommand c, NotificationAudienceType audience, Long audienceId, NotificationSenderType senderType, Account sender) {
        Set<NotificationChannel> channels = c.channels() == null ? new LinkedHashSet<>() : new LinkedHashSet<>(c.channels());
        channels.add(NotificationChannel.IN_APP);
        return messages.save(NotificationMessage.builder().type(c.type()).audienceType(audience).audienceId(audienceId)
                .senderType(senderType).senderAccount(sender).title(c.title()).body(c.body()).actionUrl(c.actionUrl())
                .publishedAt(c.publishedAt() == null ? LocalDateTime.now(clock) : c.publishedAt()).expiresAt(c.expiresAt()).channels(channels).build());
    }
    private Account requireAccount(Long id) { return accounts.findById(id).orElseThrow(() -> new ResourceNotFoundException("Account not found")); }

    private boolean isVisible(Long accountId, NotificationMessage message) {
        LocalDateTime now = LocalDateTime.now(clock);
        if (message.getPublishedAt().isAfter(now) || (message.getExpiresAt() != null && !message.getExpiresAt().isAfter(now))) return false;
        return switch (message.getAudienceType()) {
            case GLOBAL -> true;
            case ACCOUNT -> Objects.equals(message.getAudienceId(), accountId);
            case CREW -> memberships.findAllByAccount_IdAndStatus(accountId, CrewMembershipStatus.ACTIVE).stream()
                    .anyMatch(m -> Objects.equals(m.getCrew().getId(), message.getAudienceId()));
        };
    }

    public record CreateCommand(String type, String title, String body, String actionUrl, Set<NotificationChannel> channels, LocalDateTime publishedAt, LocalDateTime expiresAt) {}
    public record ManagerCreateCommand(NotificationAudienceType audienceType, List<Long> accountIds, CreateCommand message) {}
    public record Feed(List<Item> items, int unreadCount) {}
    public record Item(Long id, String type, NotificationAudienceType audienceType, NotificationSenderType senderType, String title,
                       String body, String actionUrl, Set<NotificationChannel> channels, LocalDateTime publishedAt, boolean read) {
        static Item from(NotificationMessage n, NotificationReceipt r) { return new Item(n.getId(), n.getType(), n.getAudienceType(), n.getSenderType(), n.getTitle(), n.getBody(), n.getActionUrl(), n.getChannels(), n.getPublishedAt(), r != null && r.getReadAt() != null); }
    }
}
