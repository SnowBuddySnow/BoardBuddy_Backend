package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.domain.AttendanceStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyContactType;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMember;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.RestrictionRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.StrikeRepository;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionDefinition;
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
import java.util.concurrent.atomic.AtomicInteger;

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
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PartyServiceTest {

    @Resource
    private PartyService partyService;

    @Resource
    private AccountRepository accountRepository;

    @Resource
    private AccountProfileRepository accountProfileRepository;

    @Resource
    private SchoolRepository schoolRepository;

    @Resource
    private CoreCrewRepository crewRepository;

    @Resource
    private CrewMembershipRepository crewMembershipRepository;

    @Resource
    private PartyEventRepository partyEventRepository;

    @Resource
    private StrikeRepository strikeRepository;

    @Resource
    private RestrictionRepository restrictionRepository;

    @Resource
    private TransactionTemplate transactionTemplate;

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Test
    void managerCreatesEventButIsNotAutoMember() {
        Account manager = saveManager();

        PartyEvent event = partyService.createEvent(manager.getId(), eventCommand(null, "https://open.kakao.com/o/abc"));
        partyService.openEvent(manager.getId(), event.getId());

        PartyEvent reloaded = partyEventRepository.findWithGroupsById(event.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(PartyEventStatus.OPEN);
        assertThat(reloaded.joinedCount()).isZero();
        assertThat(reloaded.getGroups()).hasSize(1);
    }

    @Test
    void nonManagerCannotCreateOpenOrCancelEvent() {
        Account manager = saveManager();
        Account member = saveProfiledAccount(saveSchool("Member School"));
        PartyEvent event = partyService.createEvent(manager.getId(), eventCommand(null, "https://open.kakao.com/o/manager"));

        assertThatThrownBy(() -> partyService.createEvent(member.getId(), eventCommand(null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only school or crew managers");
        assertThatThrownBy(() -> partyService.openEvent(member.getId(), event.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only school or crew managers");
        assertThatThrownBy(() -> partyService.cancelEvent(member.getId(), event.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only school or crew managers");
    }

    @Test
    void userWithNoSchoolProfileCannotJoin() {
        Account manager = saveManager();
        Account account = saveActiveAccount();
        PartyEvent event = openedEvent(manager, eventCommand(null, null));

        assertThatThrownBy(() -> partyService.joinEvent(account.getId(), event.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Account profile is required");
    }

    @Test
    void oneActiveMembershipPerEvent() {
        Account manager = saveManager();
        Account account = saveProfiledAccount(saveSchool("Duplicate School"));
        PartyEvent event = openedEvent(manager, eventCommand(null, null));

        partyService.joinEvent(account.getId(), event.getId());

        assertThatThrownBy(() -> partyService.joinEvent(account.getId(), event.getId()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void groupCapacityIsEnforcedByCreatingNextGroup() {
        Account manager = saveManager();
        PartyEvent event = openedEvent(manager, eventCommand(2, null));
        School firstSchool = saveSchool("Capacity A");
        School secondSchool = saveSchool("Capacity B");
        School thirdSchool = saveSchool("Capacity C");

        partyService.joinEvent(saveProfiledAccount(firstSchool).getId(), event.getId());
        partyService.joinEvent(saveProfiledAccount(secondSchool).getId(), event.getId());
        partyService.joinEvent(saveProfiledAccount(thirdSchool).getId(), event.getId());

        PartyEvent reloaded = partyEventRepository.findWithGroupsById(event.getId()).orElseThrow();
        assertThat(reloaded.getGroups()).hasSize(2);
        assertThat(reloaded.getGroups())
                .allSatisfy(group -> assertThat(group.joinedCount()).isLessThanOrEqualTo(2));
    }

    @Test
    void maxSameSchoolMembersPerGroupIsEnforced() {
        Account manager = saveManager();
        PartyEvent event = openedEvent(manager, eventCommand(10, null));
        School sameSchool = saveSchool("Same School");

        for (int i = 0; i < 5; i++) {
            partyService.joinEvent(saveProfiledAccount(sameSchool).getId(), event.getId());
        }

        PartyEvent reloaded = partyEventRepository.findWithGroupsById(event.getId()).orElseThrow();
        assertThat(reloaded.getGroups()).hasSize(2);
        assertThat(reloaded.getGroups())
                .allSatisfy(group -> assertThat(group.joinedCountBySchool(sameSchool.getId())).isLessThanOrEqualTo(4));
    }

    @Test
    void maxJoinsPerDayAndSeasonAreEnforced() {
        Account manager = saveManager();
        Account member = saveProfiledAccount(saveSchool("Limit School"));
        PartyEvent first = openedEvent(manager, eventCommandFor(LocalDateTime.now().plusDays(10), null));
        PartyEvent sameDay = openedEvent(manager, eventCommandFor(first.getStartsAt().plusHours(2), null));

        partyService.joinEvent(member.getId(), first.getId());

        assertThatThrownBy(() -> partyService.joinEvent(member.getId(), sameDay.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Daily party join limit reached");

        Account seasonMember = saveProfiledAccount(saveSchool("Season School"));
        partyService.updatePolicy(manager.getId(), new UpdatePartyPolicyCommand(10, 15, 4, 10, 1, 14, 24));
        PartyEvent seasonFirst = openedEvent(manager, eventCommandFor(LocalDateTime.now().plusDays(20), null));
        PartyEvent seasonSecond = openedEvent(manager, eventCommandFor(LocalDateTime.now().plusDays(21), null));

        partyService.joinEvent(seasonMember.getId(), seasonFirst.getId());

        assertThatThrownBy(() -> partyService.joinEvent(seasonMember.getId(), seasonSecond.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Season party join limit reached");
    }

    @Test
    void contactIsHiddenBeforeJoinAndVisibleAfterJoin() {
        Account manager = saveManager();
        Account member = saveProfiledAccount(saveSchool("Contact School"));
        PartyEvent event = openedEvent(manager, eventCommand(null, "https://open.kakao.com/o/contact"));

        assertThatThrownBy(() -> partyService.getContact(member.getId(), event.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("visible only after joining");

        partyService.joinEvent(member.getId(), event.getId());

        PartyContactView contact = partyService.getContact(member.getId(), event.getId());
        assertThat(contact.type()).isEqualTo(PartyContactType.KAKAO_OPEN_CHAT);
        assertThat(contact.value()).isEqualTo("https://open.kakao.com/o/contact");
    }

    @Test
    void noShowCreatesStrikeAndJoinRestriction() {
        Account manager = saveManager();
        Account member = saveProfiledAccount(saveSchool("No Show School"));
        PartyEvent first = openedEvent(manager, eventCommandFor(LocalDateTime.now().plusDays(10), null));
        PartyEvent blocked = openedEvent(manager, eventCommandFor(LocalDateTime.now().plusDays(12), null));

        partyService.joinEvent(member.getId(), first.getId());
        partyService.markAttendance(manager.getId(), first.getId(), member.getId(), AttendanceStatus.NO_SHOW, "missed");

        assertThat(strikeRepository.findAll()).hasSize(1);
        assertThat(restrictionRepository.findAll()).hasSize(1);
        assertThatThrownBy(() -> partyService.joinEvent(member.getId(), blocked.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("restricted");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentJoinsDoNotOversellGroupsOrSameSchoolCap() throws Exception {
        int requestCount = 40;
        Account manager = saveManager();
        PartyEvent event = openedEvent(manager, eventCommand(10, null));
        School school = saveSchool("Concurrent School");

        List<Account> accounts = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            accounts.add(saveProfiledAccount(school));
        }

        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(requestCount);
        List<Callable<Boolean>> calls = accounts.stream()
                .<Callable<Boolean>>map(account -> () -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    partyService.joinEvent(account.getId(), event.getId());
                    return true;
                })
                .toList();

        List<Future<Boolean>> futures = calls.stream().map(executor::submit).toList();
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        int succeeded = 0;
        for (Future<Boolean> future : futures) {
            try {
                if (future.get(30, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            } catch (ExecutionException ex) {
                assertThat(ex.getCause()).isInstanceOf(RuntimeException.class);
            }
        }
        executor.shutdown();
        assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        assertThat(succeeded).isGreaterThan(0);

        PartyEvent reloaded = partyEventRepository.findWithGroupsById(event.getId()).orElseThrow();
        assertThat(reloaded.joinedCount()).isEqualTo(succeeded);
        assertThat(reloaded.getGroups()).allSatisfy(group -> {
            assertThat(group.joinedCount()).isLessThanOrEqualTo(group.getCapacity());
            assertThat(group.joinedCountBySchool(school.getId())).isLessThanOrEqualTo(4);
        });
    }

    private PartyEvent openedEvent(Account manager, CreatePartyEventCommand command) {
        PartyEvent event = partyService.createEvent(manager.getId(), command);
        return partyService.openEvent(manager.getId(), event.getId());
    }

    private Account saveManager() {
        School school = saveSchool("Manager School");
        Account manager = saveProfiledAccount(school);
        transactionTemplate.executeWithoutResult(status -> {
            Account managerReference = accountRepository.getReferenceById(manager.getId());
            School schoolReference = schoolRepository.getReferenceById(school.getId());
            CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                    .name("Manager Crew " + nextValue())
                    .affiliatedSchool(schoolReference)
                    .status(CrewStatus.ACTIVE)
                    .dailyCapacity(10)
                    .capacityLimited(true)
                    .reservationPeriodLimitDays(7)
                    .crewPinHash("hash")
                    .build());
            crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                    .account(managerReference)
                    .crew(crew)
                    .role(CrewRole.MANAGER)
                    .status(CrewMembershipStatus.ACTIVE)
                    .joinedAt(LocalDateTime.now())
                    .build());
        });
        return manager;
    }

    private Account saveProfiledAccount(School school) {
        return transactionTemplate.execute(status -> {
            Account account = accountRepository.saveAndFlush(Account.builder()
                    .status(AccountStatus.ACTIVE)
                    .build());
            int value = nextValue();
            accountProfileRepository.saveAndFlush(AccountProfile.builder()
                    .account(account)
                    .displayName("Member " + value)
                    .school(schoolRepository.getReferenceById(school.getId()))
                    .studentNumber("S-" + value)
                    .build());
            return account;
        });
    }

    private Account saveActiveAccount() {
        return transactionTemplate.execute(status -> accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build()));
    }

    private School saveSchool(String name) {
        return transactionTemplate.execute(status -> schoolRepository.saveAndFlush(School.builder()
                .name(name + " " + nextValue())
                .build()));
    }

    private CreatePartyEventCommand eventCommand(Integer groupCapacity, String contactValue) {
        return eventCommandFor(LocalDateTime.now().plusDays(7), contactValue, groupCapacity);
    }

    private CreatePartyEventCommand eventCommandFor(LocalDateTime startsAt, String contactValue) {
        return eventCommandFor(startsAt, contactValue, null);
    }

    private CreatePartyEventCommand eventCommandFor(LocalDateTime startsAt, String contactValue, Integer groupCapacity) {
        return new CreatePartyEventCommand(
                "Cross School Party " + nextValue(),
                "Manager organized cross-school event.",
                startsAt.withNano(0),
                "Main Slope",
                groupCapacity,
                contactValue == null ? null : PartyContactType.KAKAO_OPEN_CHAT,
                contactValue,
                "Join after assignment"
        );
    }

    private static int nextValue() {
        return SEQUENCE.incrementAndGet();
    }

    @TestConfiguration
    static class TransactionTemplateConfig {

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            return template;
        }
    }
}
