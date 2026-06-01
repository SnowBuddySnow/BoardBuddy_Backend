package com.boardbuddy.boardbuddyserver.party.application;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.party.domain.Party;
import com.boardbuddy.boardbuddyserver.party.domain.PartyJoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMember;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberRole;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

@Service
@RequiredArgsConstructor
public class PartyService {

    private static final int MAX_OPTIMISTIC_RETRIES = 200;

    private final AccountRepository accountRepository;
    private final PartyRepository partyRepository;
    private final TransactionTemplate transactionTemplate;

    @Transactional
    public Party createParty(Long hostAccountId, CreatePartyCommand command) {
        Account host = findActiveAccount(hostAccountId);
        int capacity = command.capacity() == null ? Party.DEFAULT_CAPACITY : command.capacity();
        if (capacity <= 0) {
            throw new IllegalArgumentException("Party capacity must be greater than zero");
        }

        Party party = Party.builder()
                .hostAccount(host)
                .title(command.title())
                .description(command.description())
                .startsAt(command.startsAt())
                .locationName(command.locationName())
                .capacity(capacity)
                .joinPolicy(command.joinPolicy() == null ? PartyJoinPolicy.OPEN_JOIN : command.joinPolicy())
                .status(PartyStatus.OPEN)
                .build();

        party.addMember(host, PartyMemberRole.HOST);

        if (capacity == 1) {
            party.markFull();
        }

        return partyRepository.save(party);
    }

    @Transactional(readOnly = true)
    public List<Party> listOpenParties() {
        return partyRepository.findByStatusOrderByStartsAtAsc(PartyStatus.OPEN);
    }

    @Transactional(readOnly = true)
    public Party getParty(Long partyId) {
        return findParty(partyId);
    }

    @Transactional(readOnly = true)
    public long countJoinedMembers(Long partyId) {
        return partyRepository.countJoinedMembers(partyId);
    }

    public PartyMember joinParty(Long accountId, Long partyId) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_OPTIMISTIC_RETRIES; attempt++) {
            try {
                return transactionTemplate.execute(status -> joinPartyOnce(accountId, partyId));
            } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException | TransactionSystemException ex) {
                lastFailure = ex;
            }
        }
        throw new IllegalStateException("Party join contention remained after retries", lastFailure);
    }

    @Transactional
    public void leaveParty(Long accountId, Long partyId) {
        Account account = findAccount(accountId);
        Party party = findPartyWithMembers(partyId);
        party.removeMember(account);
        partyRepository.save(party);
    }

    @Transactional
    public Party cancelParty(Long hostAccountId, Long partyId) {
        Account host = findAccount(hostAccountId);
        Party party = findParty(partyId);
        if (!party.isHostedBy(host)) {
            throw new IllegalStateException("Only the party host can cancel the party");
        }
        party.cancel();
        return party;
    }

    private PartyMember joinPartyOnce(Long accountId, Long partyId) {
        Account account = findActiveAccount(accountId);
        Party party = findPartyWithMembers(partyId);

        PartyMember member = party.addMember(account, PartyMemberRole.MEMBER);
        partyRepository.saveAndFlush(party);
        return member;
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

    private Party findParty(Long partyId) {
        return partyRepository.findWithHostAccountById(partyId)
                .orElseThrow(() -> new IllegalArgumentException("Party not found: " + partyId));
    }

    private Party findPartyWithMembers(Long partyId) {
        return partyRepository.findWithMembersAndHostById(partyId)
                .orElseThrow(() -> new IllegalArgumentException("Party not found: " + partyId));
    }
}
