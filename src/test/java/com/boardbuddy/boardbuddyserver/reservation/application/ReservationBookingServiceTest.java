package com.boardbuddy.boardbuddyserver.reservation.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:reservation-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.jdbc.time_zone=UTC"
})
@Import({ReservationBookingService.class, ReservationBookingServiceTest.TransactionTemplateConfig.class})
class ReservationBookingServiceTest {

    private static final AtomicInteger CREW_SEQUENCE = new AtomicInteger();

    @jakarta.annotation.Resource
    private ReservationBookingService reservationBookingService;

    @jakarta.annotation.Resource
    private AccountRepository accountRepository;

    @jakarta.annotation.Resource
    private CoreCrewRepository crewRepository;

    @jakarta.annotation.Resource
    private CrewMembershipRepository crewMembershipRepository;

    @jakarta.annotation.Resource
    private ReservationDayRepository reservationDayRepository;



    @Test
    void reserveMemberCreatesConfirmedReservationWhenCapacityRemains() {
        LocalDate reservationDate = LocalDate.now().plusDays(7);
        CoreCrew crew = saveCrew(20);
        Account account = saveMember(crew);

        ReservationBookingResult result = reservationBookingService.reserveMember(account.getId(), crew.getId(), reservationDate);
        ReservationDay reservationDay = reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate).orElseThrow();

        assertThat(result.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(reservationDay.getBookings().stream().filter(b -> b.getStatus() == ReservationStatus.CONFIRMED).count())
                .isEqualTo(1);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentMemberReservationsUseOptimisticLockingWithoutOversellingCapacity() throws Exception {
        int requestCount = 150;
        int capacity = 20;
        LocalDate reservationDate = LocalDate.now().plusDays(14);
        CoreCrew crew = saveCrew(capacity);
        ReservationDay reservationDay = reservationDayRepository.saveAndFlush(ReservationDay.builder()
                .crew(crew)
                .reservationDate(reservationDate)
                .capacityLimited(true)
                .capacity(capacity)
                .build());

        List<Account> accounts = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            accounts.add(saveMember(crew));
        }

        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(requestCount);
        List<Callable<ReservationBookingResult>> calls = accounts.stream()
                .<Callable<ReservationBookingResult>>map(account -> () -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return reservationBookingService.reserveMember(account.getId(), crew.getId(), reservationDate);
                })
                .toList();

        List<Future<ReservationBookingResult>> futures = calls.stream()
                .map(executor::submit)
                .toList();
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        List<ReservationBookingResult> results = new ArrayList<>();
        for (Future<ReservationBookingResult> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        executor.shutdown();
        assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        ReservationDay reloaded = reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate).orElseThrow();
        long confirmed = reloaded.getBookings().stream().filter(b -> b.getStatus() == ReservationStatus.CONFIRMED).count();
        long waiting = reloaded.getBookings().stream().filter(b -> b.getStatus() == ReservationStatus.WAITING).count();

        assertThat(results).hasSize(requestCount);
        assertThat(confirmed).isEqualTo(capacity);
        assertThat(waiting).isEqualTo(requestCount - capacity);
        assertThat(reloaded.getVersion())
                .isGreaterThanOrEqualTo(requestCount);
    }

    private CoreCrew saveCrew(int dailyCapacity) {
        return crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Snow Club " + CREW_SEQUENCE.incrementAndGet())
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(dailyCapacity)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPinHash("hashed-pin")
                .build());
    }

    private Account saveMember(CoreCrew crew) {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                .account(account)
                .crew(crew)
                .role(CrewRole.MEMBER)
                .status(CrewMembershipStatus.ACTIVE)
                .joinedAt(LocalDateTime.now())
                .build());
        return account;
    }

    @TestConfiguration
    static class TransactionTemplateConfig {

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }
    }
}
