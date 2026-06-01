package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.party.domain.Party;
import com.boardbuddy.boardbuddyserver.party.domain.PartyJoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMember;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberRole;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:party-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.jdbc.time_zone=UTC"
})
@Import({PartyService.class, PartyServiceTest.TransactionTemplateConfig.class})
class PartyServiceTest {

    @jakarta.annotation.Resource
    private PartyService partyService;

    @jakarta.annotation.Resource
    private AccountRepository accountRepository;

    @jakarta.annotation.Resource
    private PartyRepository partyRepository;



    @Test
    void createPartyAddsHostAsJoinedMember() {
        Account host = saveActiveAccount();

        Party party = partyService.createParty(host.getId(), command(null));

        Party reloaded = partyRepository.findWithMembersAndHostById(party.getId()).orElseThrow();
        assertThat(reloaded.getCapacity()).isEqualTo(Party.DEFAULT_CAPACITY);
        assertThat(reloaded.getMembers().stream().filter(m -> m.getStatus() == PartyMemberStatus.JOINED).count())
                .isEqualTo(1);
        PartyMember hostMember = reloaded.getMembers().stream()
                .filter(m -> m.getAccount().getId().equals(host.getId()) && m.getStatus() == PartyMemberStatus.JOINED)
                .findFirst()
                .orElseThrow();
        assertThat(hostMember.getRole()).isEqualTo(PartyMemberRole.HOST);
    }

    @Test
    void accountCanJoinOpenParty() {
        Account host = saveActiveAccount();
        Account member = saveActiveAccount();
        Party party = partyService.createParty(host.getId(), command(10));

        PartyMember joined = partyService.joinParty(member.getId(), party.getId());

        assertThat(joined.getRole()).isEqualTo(PartyMemberRole.MEMBER);
        
        Party reloaded = partyRepository.findWithMembersAndHostById(party.getId()).orElseThrow();
        assertThat(reloaded.getMembers().stream().filter(m -> m.getStatus() == PartyMemberStatus.JOINED).count())
                .isEqualTo(2);
    }

    @Test
    void duplicateJoinRejected() {
        Account host = saveActiveAccount();
        Account member = saveActiveAccount();
        Party party = partyService.createParty(host.getId(), command(10));
        partyService.joinParty(member.getId(), party.getId());

        assertThatThrownBy(() -> partyService.joinParty(member.getId(), party.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already an active party member");
    }

    @Test
    void pendingAccountCannotCreateOrJoinParty() {
        Account host = saveActiveAccount();
        Account pendingAccount = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.PENDING_PROFILE)
                .build());
        Party party = partyService.createParty(host.getId(), command(10));

        assertThatThrownBy(() -> partyService.createParty(pendingAccount.getId(), command(10)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only active accounts");
        assertThatThrownBy(() -> partyService.joinParty(pendingAccount.getId(), party.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only active accounts");
    }

    @Test
    void partyCannotExceedCapacity() {
        Account host = saveActiveAccount();
        Account firstMember = saveActiveAccount();
        Account blockedMember = saveActiveAccount();
        Party party = partyService.createParty(host.getId(), command(2));

        partyService.joinParty(firstMember.getId(), party.getId());

        assertThatThrownBy(() -> partyService.joinParty(blockedMember.getId(), party.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not open for direct join");
        
        Party reloaded = partyRepository.findWithMembersAndHostById(party.getId()).orElseThrow();
        assertThat(reloaded.getMembers().stream().filter(m -> m.getStatus() == PartyMemberStatus.JOINED).count())
                .isEqualTo(2);
        assertThat(reloaded.getStatus()).isEqualTo(PartyStatus.FULL);
    }

    @Test
    void leavingFullPartyReopensParty() {
        Account host = saveActiveAccount();
        Account member = saveActiveAccount();
        Party party = partyService.createParty(host.getId(), command(2));
        partyService.joinParty(member.getId(), party.getId());

        partyService.leaveParty(member.getId(), party.getId());

        Party reloaded = partyRepository.findWithMembersAndHostById(party.getId()).orElseThrow();
        assertThat(reloaded.getMembers().stream().filter(m -> m.getStatus() == PartyMemberStatus.JOINED).count())
                .isEqualTo(1);
        assertThat(reloaded.getStatus()).isEqualTo(PartyStatus.OPEN);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentJoinAttemptsDoNotOversellCapacity() throws Exception {
        int requestCount = 150;
        int capacity = 10;
        Account host = saveActiveAccount();
        Party party = partyService.createParty(host.getId(), command(capacity));

        List<Account> accounts = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            accounts.add(saveActiveAccount());
        }

        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(requestCount);
        List<Callable<Boolean>> calls = accounts.stream()
                .<Callable<Boolean>>map(account -> () -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    partyService.joinParty(account.getId(), party.getId());
                    return true;
                })
                .toList();

        List<Future<Boolean>> futures = calls.stream()
                .map(executor::submit)
                .toList();
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        int succeeded = 0;
        int failed = 0;
        for (Future<Boolean> future : futures) {
            try {
                if (future.get(30, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            } catch (ExecutionException ex) {
                failed++;
                assertThat(ex.getCause()).isInstanceOf(IllegalStateException.class);
            }
        }
        executor.shutdown();
        assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        Party reloaded = partyRepository.findWithMembersAndHostById(party.getId()).orElseThrow();
        long joinedCount = reloaded.getMembers().stream().filter(m -> m.getStatus() == PartyMemberStatus.JOINED).count();

        assertThat(joinedCount).isEqualTo(capacity);
        assertThat(succeeded).isEqualTo(capacity - 1);
        assertThat(failed).isEqualTo(requestCount - succeeded);
        assertThat(reloaded.getStatus()).isEqualTo(PartyStatus.FULL);
        assertThat(reloaded.getVersion()).isGreaterThanOrEqualTo(capacity - 1);
    }

    private Account saveActiveAccount() {
        return accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
    }

    private CreatePartyCommand command(Integer capacity) {
        return new CreatePartyCommand(
                "Open Park Session",
                "Meet for laps and snacks.",
                LocalDateTime.now().plusDays(7),
                "Main Slope",
                capacity,
                PartyJoinPolicy.OPEN_JOIN
        );
    }

    @TestConfiguration
    static class TransactionTemplateConfig {

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }
    }
}
