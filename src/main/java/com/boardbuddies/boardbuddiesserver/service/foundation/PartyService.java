package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.Party;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyJoinPolicy;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMember;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMemberRole;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMemberStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyStatus;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.PartyMemberRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.PartyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PartyService {

    private static final int MAX_OPTIMISTIC_RETRIES = 200;

    private final AccountRepository accountRepository;
    private final PartyRepository partyRepository;
    private final PartyMemberRepository partyMemberRepository;
    private final TransactionTemplate transactionTemplate;

    @Transactional
    public Party createParty(Long hostAccountId, CreatePartyCommand command) {
        Account host = findActiveAccount(hostAccountId);
        int capacity = command.capacity() == null ? Party.DEFAULT_CAPACITY : command.capacity();
        if (capacity <= 0) {
            throw new IllegalArgumentException("Party capacity must be greater than zero");
        }

        Party party = partyRepository.save(Party.builder()
                .hostAccount(host)
                .title(command.title())
                .description(command.description())
                .startsAt(command.startsAt())
                .locationName(command.locationName())
                .capacity(capacity)
                .joinPolicy(command.joinPolicy() == null ? PartyJoinPolicy.OPEN_JOIN : command.joinPolicy())
                .status(PartyStatus.OPEN)
                .build());

        partyMemberRepository.save(PartyMember.builder()
                .party(party)
                .account(host)
                .role(PartyMemberRole.HOST)
                .status(PartyMemberStatus.JOINED)
                .joinedAt(LocalDateTime.now())
                .build());

        if (capacity == 1) {
            party.markFull();
        }

        return party;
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
        return partyMemberRepository.countByPartyIdAndStatus(partyId, PartyMemberStatus.JOINED);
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
        Party party = findParty(partyId);
        if (party.isHostedBy(account)) {
            throw new IllegalStateException("Party host cannot leave; cancel the party instead");
        }

        PartyMember member = partyMemberRepository.findByPartyAndAccountAndStatus(
                        party,
                        account,
                        PartyMemberStatus.JOINED
                )
                .orElseThrow(() -> new IllegalStateException("Account is not an active party member"));
        member.leave();
        party.reopen();
        party.touchForOptimisticLock();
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
        Party party = findParty(partyId);

        if (!party.isOpenForDirectJoin()) {
            throw new IllegalStateException("Party is not open for direct join");
        }
        if (partyMemberRepository.existsByPartyAndAccountAndStatus(party, account, PartyMemberStatus.JOINED)) {
            throw new IllegalStateException("Account is already an active party member");
        }

        long joinedCount = partyMemberRepository.countByPartyAndStatus(party, PartyMemberStatus.JOINED);
        if (joinedCount >= party.getCapacity()) {
            party.markFull();
            party.touchForOptimisticLock();
            partyRepository.saveAndFlush(party);
            throw new IllegalStateException("Party is full");
        }

        PartyMember member = PartyMember.builder()
                .party(party)
                .account(account)
                .role(PartyMemberRole.MEMBER)
                .status(PartyMemberStatus.JOINED)
                .joinedAt(LocalDateTime.now())
                .build();

        if (joinedCount + 1 >= party.getCapacity()) {
            party.markFull();
        }
        party.touchForOptimisticLock();
        partyRepository.saveAndFlush(party);
        return partyMemberRepository.saveAndFlush(member);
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
}
