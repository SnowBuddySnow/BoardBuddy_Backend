package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.domain.AttendanceRecord;
import com.boardbuddy.boardbuddyserver.party.domain.AttendanceStatus;
import com.boardbuddy.boardbuddyserver.party.domain.ManagerActionLog;
import com.boardbuddy.boardbuddyserver.party.domain.PartyContact;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyGlobalPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMember;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus;
import com.boardbuddy.boardbuddyserver.party.domain.Restriction;
import com.boardbuddy.boardbuddyserver.party.domain.RestrictionStatus;
import com.boardbuddy.boardbuddyserver.party.domain.RestrictionType;
import com.boardbuddy.boardbuddyserver.party.domain.Strike;
import com.boardbuddy.boardbuddyserver.party.domain.StrikeStatus;
import com.boardbuddy.boardbuddyserver.party.infrastructure.AttendanceRecordRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.ManagerActionLogRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyContactRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyGlobalPolicyRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyMemberRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.RestrictionRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.StrikeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PartyService {

    private static final int MAX_OPTIMISTIC_RETRIES = 200;
    private static final Set<CrewRole> PARTY_MANAGER_ROLES = Set.of(
            CrewRole.MANAGER,
            CrewRole.PRESIDENT,
            CrewRole.DEV
    );

    private final AccountRepository accountRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final PartyGlobalPolicyRepository partyGlobalPolicyRepository;
    private final PartyEventRepository partyEventRepository;
    private final PartyContactRepository partyContactRepository;
    private final PartyMemberRepository partyMemberRepository;
    private final AttendanceRecordRepository attendanceRecordRepository;
    private final StrikeRepository strikeRepository;
    private final RestrictionRepository restrictionRepository;
    private final ManagerActionLogRepository managerActionLogRepository;
    private final TransactionTemplate transactionTemplate;

    @Transactional(readOnly = true)
    public PartyGlobalPolicy getPolicy() {
        return partyGlobalPolicyRepository.findById(PartyGlobalPolicy.SINGLETON_ID)
                .orElseGet(PartyGlobalPolicy::defaults);
    }

    @Transactional
    public PartyGlobalPolicy updatePolicy(Long managerAccountId, UpdatePartyPolicyCommand command) {
        Account manager = requireManager(managerAccountId);
        PartyGlobalPolicy policy = partyGlobalPolicyRepository.findById(PartyGlobalPolicy.SINGLETON_ID)
                .orElseGet(PartyGlobalPolicy::defaults);

        policy.update(
                command.defaultGroupCapacity(),
                command.maxGroupCapacity(),
                command.maxMembersPerSchoolPerGroup(),
                command.maxJoinsPerDay(),
                command.maxJoinsPerSeason(),
                command.noShowRestrictionDays(),
                command.lateCancelCutoffHours()
        );

        PartyGlobalPolicy saved = partyGlobalPolicyRepository.save(policy);
        log(manager, null, null, "PARTY_POLICY_UPDATED", "Global party policy updated");
        return saved;
    }

    @Transactional
    public PartyEvent createEvent(Long managerAccountId, CreatePartyEventCommand command) {
        Account manager = requireManager(managerAccountId);
        PartyGlobalPolicy policy = getPolicy();
        int groupCapacity = command.groupCapacity() == null ? policy.getDefaultGroupCapacity() : command.groupCapacity();
        if (groupCapacity <= 0 || groupCapacity > policy.getMaxGroupCapacity()) {
            throw new IllegalArgumentException("Group capacity must be positive and at most the configured max");
        }
        validateContact(command);

        PartyEvent event = PartyEvent.builder()
                .createdByManager(manager)
                .title(command.title())
                .description(command.description())
                .startsAt(command.startsAt())
                .locationName(command.locationName())
                .status(PartyEventStatus.DRAFT)
                .groupCapacity(groupCapacity)
                .maxMembersPerSchoolPerGroup(policy.getMaxMembersPerSchoolPerGroup())
                .maxJoinsPerDay(policy.getMaxJoinsPerDay())
                .maxJoinsPerSeason(policy.getMaxJoinsPerSeason())
                .noShowRestrictionDays(policy.getNoShowRestrictionDays())
                .lateCancelCutoffHours(policy.getLateCancelCutoffHours())
                .build();

        PartyEvent saved = partyEventRepository.saveAndFlush(event);
        if (command.contactType() != null) {
            partyContactRepository.save(PartyContact.builder()
                    .event(saved)
                    .type(command.contactType())
                    .value(command.contactValue())
                    .note(command.contactNote())
                    .build());
        }
        log(manager, null, saved, "PARTY_EVENT_CREATED", "Party event created");
        return saved;
    }

    @Transactional
    public PartyEvent openEvent(Long managerAccountId, Long eventId) {
        Account manager = requireManager(managerAccountId);
        PartyEvent event = findEventWithGroups(eventId);
        event.open();
        log(manager, null, event, "PARTY_EVENT_OPENED", "Party event opened");
        return event;
    }

    @Transactional
    public PartyEvent cancelEvent(Long managerAccountId, Long eventId) {
        Account manager = requireManager(managerAccountId);
        PartyEvent event = findEventWithGroups(eventId);
        event.cancel();
        log(manager, null, event, "PARTY_EVENT_CANCELED", "Party event canceled");
        return event;
    }

    @Transactional
    public PartyEvent completeEvent(Long managerAccountId, Long eventId) {
        Account manager = requireManager(managerAccountId);
        PartyEvent event = findEventWithGroups(eventId);
        event.complete();
        log(manager, null, event, "PARTY_EVENT_COMPLETED", "Party event completed");
        return event;
    }

    @Transactional(readOnly = true)
    public List<PartyEvent> listOpenEvents() {
        return partyEventRepository.findByStatusOrderByStartsAtAsc(PartyEventStatus.OPEN);
    }

    @Transactional(readOnly = true)
    public PartyEvent getEvent(Long eventId) {
        return findEventWithGroups(eventId);
    }

    public PartyMember joinEvent(Long accountId, Long eventId) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_OPTIMISTIC_RETRIES; attempt++) {
            try {
                return transactionTemplate.execute(status -> joinEventOnce(accountId, eventId));
            } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException | TransactionSystemException ex) {
                lastFailure = ex;
            }
        }
        throw new IllegalStateException("Party event join contention remained after retries", lastFailure);
    }

    @Transactional
    public PartyMember leaveEvent(Long accountId, Long eventId) {
        Account account = findActiveAccount(accountId);
        PartyEvent event = findEventWithGroups(eventId);
        PartyMember member = event.findActiveMember(account);
        event.leave(account);

        AttendanceStatus cancellationStatus = LocalDateTime.now().isBefore(
                event.getStartsAt().minusHours(event.getLateCancelCutoffHours())
        ) ? AttendanceStatus.CANCELED_IN_TIME : AttendanceStatus.CANCELED_LATE;

        AttendanceRecord record = attendanceRecordRepository.findByEventAndAccount(event, account)
                .orElseGet(() -> AttendanceRecord.builder()
                        .event(event)
                        .group(member.getGroup())
                        .account(account)
                        .status(AttendanceStatus.EXPECTED)
                        .build());
        record.mark(cancellationStatus, null, "Member left the event");
        attendanceRecordRepository.save(record);
        return member;
    }

    @Transactional(readOnly = true)
    public PartyContactView getContact(Long accountId, Long eventId) {
        Account account = findActiveAccount(accountId);
        PartyEvent event = findEventWithGroups(eventId);
        if (!isManager(account) && !event.hasActiveMember(account)) {
            throw new IllegalStateException("Party contact is visible only after joining");
        }
        PartyContact contact = partyContactRepository.findByEvent(event)
                .orElseThrow(() -> new IllegalArgumentException("Party contact not found: " + eventId));
        return new PartyContactView(contact.getType(), contact.getValue(), contact.getNote());
    }

    @Transactional
    public AttendanceRecord markAttendance(
            Long managerAccountId,
            Long eventId,
            Long targetAccountId,
            AttendanceStatus attendanceStatus,
            String note
    ) {
        Account manager = requireManager(managerAccountId);
        Account target = findActiveAccount(targetAccountId);
        PartyEvent event = findEventWithGroups(eventId);
        PartyMember member = event.findActiveMember(target);
        AttendanceRecord record = attendanceRecordRepository.findByEventAndAccount(event, target)
                .orElseGet(() -> AttendanceRecord.builder()
                        .event(event)
                        .group(member.getGroup())
                        .account(target)
                        .status(AttendanceStatus.EXPECTED)
                        .build());
        record.mark(attendanceStatus, manager, note);
        AttendanceRecord saved = attendanceRecordRepository.save(record);

        if (attendanceStatus == AttendanceStatus.NO_SHOW) {
            LocalDateTime now = LocalDateTime.now();
            strikeRepository.save(Strike.builder()
                    .account(target)
                    .event(event)
                    .reason("PARTY_NO_SHOW")
                    .severity(1)
                    .status(StrikeStatus.ACTIVE)
                    .expiresAt(now.plusDays(event.getNoShowRestrictionDays()))
                    .build());
            restrictionRepository.save(Restriction.builder()
                    .account(target)
                    .type(RestrictionType.PARTY_JOIN)
                    .reason("PARTY_NO_SHOW")
                    .startsAt(now)
                    .endsAt(now.plusDays(event.getNoShowRestrictionDays()))
                    .status(RestrictionStatus.ACTIVE)
                    .build());
        }

        log(manager, target, event, "PARTY_ATTENDANCE_MARKED", attendanceStatus.name());
        return saved;
    }

    private PartyMember joinEventOnce(Long accountId, Long eventId) {
        Account account = findActiveAccount(accountId);
        School school = requireProfileSchool(account);
        assertNotRestricted(account);

        PartyEvent event = findEventWithGroups(eventId);
        assertJoinLimits(account, event);

        PartyMember member = event.assignToGroup(account, school);
        partyEventRepository.saveAndFlush(event);
        PartyMember persistedMember = partyMemberRepository.findByEventAndAccountAndStatus(
                event,
                account,
                PartyMemberStatus.JOINED
        ).orElse(member);
        attendanceRecordRepository.save(AttendanceRecord.builder()
                .event(event)
                .group(persistedMember.getGroup())
                .account(account)
                .status(AttendanceStatus.EXPECTED)
                .build());
        return persistedMember;
    }

    private void assertJoinLimits(Account account, PartyEvent event) {
        LocalDate eventDate = event.getStartsAt().toLocalDate();
        LocalDateTime dayStart = eventDate.atStartOfDay();
        LocalDateTime nextDayStart = eventDate.plusDays(1).atStartOfDay();
        if (partyMemberRepository.countJoinedBetween(account, dayStart, nextDayStart) >= event.getMaxJoinsPerDay()) {
            throw new IllegalStateException("Daily party join limit reached");
        }

        LocalDateTime seasonStart = LocalDate.of(eventDate.getYear(), 1, 1).atStartOfDay();
        LocalDateTime nextSeasonStart = LocalDate.of(eventDate.getYear() + 1, 1, 1).atStartOfDay();
        if (partyMemberRepository.countJoinedBetween(account, seasonStart, nextSeasonStart) >= event.getMaxJoinsPerSeason()) {
            throw new IllegalStateException("Season party join limit reached");
        }
    }

    private void assertNotRestricted(Account account) {
        LocalDateTime now = LocalDateTime.now();
        if (restrictionRepository.existsByAccountAndTypeAndStatusAndStartsAtLessThanEqualAndEndsAtAfter(
                account,
                RestrictionType.PARTY_JOIN,
                RestrictionStatus.ACTIVE,
                now,
                now
        )) {
            throw new IllegalStateException("Account is restricted from joining party events");
        }
    }

    private Account requireManager(Long accountId) {
        Account account = findActiveAccount(accountId);
        if (!isManager(account)) {
            throw new IllegalStateException("Only school or crew managers can manage party events");
        }
        return account;
    }

    private boolean isManager(Account account) {
        return crewMembershipRepository.existsByAccountAndStatusAndRoleIn(
                account,
                CrewMembershipStatus.ACTIVE,
                PARTY_MANAGER_ROLES
        );
    }

    private Account findAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private Account findActiveAccount(Long accountId) {
        Account account = findAccount(accountId);
        if (!account.isActive()) {
            throw new IllegalStateException("Only active accounts can use party features");
        }
        return account;
    }

    private School requireProfileSchool(Account account) {
        AccountProfile profile = accountProfileRepository.findByAccount(account)
                .orElseThrow(() -> new IllegalStateException("Account profile is required to join party events"));
        if (profile.getSchool() == null) {
            throw new IllegalStateException("School profile is required to join party events");
        }
        return profile.getSchool();
    }

    private PartyEvent findEventWithGroups(Long eventId) {
        return partyEventRepository.findWithGroupsById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Party event not found: " + eventId));
    }

    private void validateContact(CreatePartyEventCommand command) {
        if (command.contactType() == null && isBlank(command.contactValue())) {
            return;
        }
        if (command.contactType() == null || isBlank(command.contactValue())) {
            throw new IllegalArgumentException("Party contact type and value must be provided together");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void log(Account manager, Account target, PartyEvent event, String actionType, String reason) {
        managerActionLogRepository.save(ManagerActionLog.builder()
                .managerAccount(manager)
                .targetAccount(target)
                .event(event)
                .actionType(actionType)
                .reason(reason)
                .build());
    }
}
