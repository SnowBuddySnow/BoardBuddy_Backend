package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInviteLinkRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OrganizerGroupInviteLinkService {

    private static final int TOKEN_BYTES = 32;
    private static final int MAX_EXPIRY_HOURS = 24 * 30;
    private static final int MAX_USES = 100;

    private final Clock clock;
    private final AccountRepository accountRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final CrewEventManagerAssignmentRepository eventManagerAssignmentRepository;
    private final EventOrganizerGroupMembershipRepository membershipRepository;
    private final EventOrganizerGroupCrewRepository groupCrewRepository;
    private final EventOrganizerGroupInviteLinkRepository inviteLinkRepository;
    private final OrganizerGroupService organizerGroupService;
    private final SecureRandom secureRandom = new SecureRandom();

    @Transactional
    public CreatedInviteLink create(
            Long accountId,
            Long groupId,
            EventOrganizerGroupRole proposedRole,
            OrganizerInviteEligibilityPolicy eligibilityPolicy,
            int expiresInHours,
            Integer maxUses
    ) {
        Account creator = requireAccount(accountId);
        EventOrganizerGroup group = organizerGroupService.requireInviteLinkManagement(accountId, groupId);
        validateConfiguration(proposedRole, eligibilityPolicy, expiresInHours, maxUses);

        String rawToken = generateToken();
        EventOrganizerGroupInviteLink link = inviteLinkRepository.save(
                EventOrganizerGroupInviteLink.builder()
                        .eventOrganizerGroup(group)
                        .createdByAccount(creator)
                        .proposedRole(proposedRole)
                        .eligibilityPolicy(eligibilityPolicy)
                        .tokenHash(sha256(rawToken))
                        .expiresAt(now().plusHours(expiresInHours))
                        .maxUses(maxUses)
                        .build()
        );
        return new CreatedInviteLink(link, rawToken);
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupInviteLink> list(Long accountId, Long groupId) {
        organizerGroupService.requireInviteLinkManagement(accountId, groupId);
        return inviteLinkRepository.findByEventOrganizerGroupIdOrderByCreatedAtDesc(groupId);
    }

    @Transactional
    public void revoke(Long accountId, Long groupId, Long inviteLinkId) {
        organizerGroupService.requireInviteLinkManagement(accountId, groupId);
        EventOrganizerGroupInviteLink link = inviteLinkRepository.findById(inviteLinkId)
                .filter(item -> item.getEventOrganizerGroup().getId().equals(groupId))
                .orElseThrow(() -> new ResourceNotFoundException("Invitation link not found"));
        link.revoke(now());
        inviteLinkRepository.save(link);
    }

    @Transactional(readOnly = true)
    public InviteLinkPreview preview(Long accountId, String rawToken) {
        Account account = requireAccount(accountId);
        EventOrganizerGroupInviteLink link = inviteLinkRepository.findByTokenHash(sha256(rawToken))
                .orElseThrow(() -> new ResourceNotFoundException("Invitation link not found"));
        Eligibility eligibility = evaluateEligibility(account, link, now());
        return new InviteLinkPreview(link, eligibility.eligible(), eligibility.reason());
    }

    @Transactional
    public EventOrganizerGroupMembership accept(Long accountId, String rawToken) {
        Account account = requireAccount(accountId);
        EventOrganizerGroupInviteLink link = inviteLinkRepository.findByTokenHashForUpdate(sha256(rawToken))
                .orElseThrow(() -> new ResourceNotFoundException("Invitation link not found"));
        LocalDateTime now = now();
        Eligibility eligibility = evaluateEligibility(account, link, now);
        if (!link.isAvailable(now)) {
            throw new IllegalStateException("Invitation link is expired, exhausted, or revoked");
        }
        if (!eligibility.eligible()) {
            throw new ForbiddenException(eligibility.reason());
        }

        CrewMembership crewMembership = requireActiveCrewMembership(account);
        EventOrganizerGroupMembership membership = membershipRepository.save(
                EventOrganizerGroupMembership.builder()
                        .eventOrganizerGroup(link.getEventOrganizerGroup())
                        .account(account)
                        .crew(crewMembership.getCrew())
                        .role(link.getProposedRole())
                        .build()
        );
        ensureGroupCrew(link.getEventOrganizerGroup(), crewMembership);
        link.recordUse(now);
        inviteLinkRepository.save(link);
        return membership;
    }

    public String statusOf(EventOrganizerGroupInviteLink link) {
        if (link.getRevokedAt() != null) return "REVOKED";
        if (link.isExpired(now())) return "EXPIRED";
        if (link.isExhausted()) return "EXHAUSTED";
        return "ACTIVE";
    }

    private Eligibility evaluateEligibility(
            Account account,
            EventOrganizerGroupInviteLink link,
            LocalDateTime now
    ) {
        if (!link.isAvailable(now)) {
            return new Eligibility(false, "Invitation link is expired, exhausted, or revoked");
        }
        if (membershipRepository.existsByEventOrganizerGroupIdAndAccountId(
                link.getEventOrganizerGroup().getId(), account.getId()
        )) {
            return new Eligibility(false, "You already belong to this organizer group");
        }

        CrewMembership membership = crewMembershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        if (membership == null) {
            return new Eligibility(false, "An active crew membership is required");
        }
        if (!membership.getCrew().isActive()) {
            return new Eligibility(false, "The crew is not active");
        }

        if (membership.getRole() == CrewRole.CREW_CAPTAIN) {
            return new Eligibility(true, "Eligible as a crew captain");
        }
        if (eventManagerAssignmentRepository.existsByCrewAndAccount(membership.getCrew(), account)) {
            return new Eligibility(true, "Eligible as an assigned event manager");
        }
        boolean crewLeader = membership.getRole() == CrewRole.CREW_MANAGER;
        if (link.getEligibilityPolicy() == OrganizerInviteEligibilityPolicy.CREW_LEADERS_OR_EVENT_MANAGERS
                && crewLeader) {
            return new Eligibility(true, "Eligible as a crew manager or captain");
        }
        return new Eligibility(
                false,
                link.getEligibilityPolicy() == OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY
                        ? "This link requires a crew captain or assigned event manager"
                        : "This link requires a crew manager, captain, or assigned event manager"
        );
    }

    private void validateConfiguration(
            EventOrganizerGroupRole proposedRole,
            OrganizerInviteEligibilityPolicy eligibilityPolicy,
            int expiresInHours,
            Integer maxUses
    ) {
        if (proposedRole == null || proposedRole == EventOrganizerGroupRole.EVENT_GROUP_OWNER) {
            throw new IllegalArgumentException("Invitation links may grant manager or viewer only");
        }
        if (eligibilityPolicy == null) {
            throw new IllegalArgumentException("Invitation eligibility policy is required");
        }
        if (expiresInHours < 1 || expiresInHours > MAX_EXPIRY_HOURS) {
            throw new IllegalArgumentException("Invitation link expiry must be between 1 and 720 hours");
        }
        if (maxUses != null && (maxUses < 1 || maxUses > MAX_USES)) {
            throw new IllegalArgumentException("Invitation link max uses must be between 1 and 100");
        }
    }

    private void ensureGroupCrew(EventOrganizerGroup group, CrewMembership crewMembership) {
        if (!groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(
                group.getId(), crewMembership.getCrew().getId()
        )) {
            groupCrewRepository.save(EventOrganizerGroupCrew.builder()
                    .eventOrganizerGroup(group)
                    .crew(crewMembership.getCrew())
                    .build());
        }
    }

    private CrewMembership requireActiveCrewMembership(Account account) {
        return crewMembershipRepository.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("An active crew membership is required"));
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256(String rawToken) {
        if (rawToken == null || rawToken.length() < 20 || rawToken.length() > 200) {
            throw new ResourceNotFoundException("Invitation link not found");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(rawToken.getBytes(StandardCharsets.UTF_8))
            );
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record CreatedInviteLink(EventOrganizerGroupInviteLink link, String rawToken) {}

    public record InviteLinkPreview(
            EventOrganizerGroupInviteLink link,
            boolean eligible,
            String eligibilityReason
    ) {}

    private record Eligibility(boolean eligible, String reason) {}
}
