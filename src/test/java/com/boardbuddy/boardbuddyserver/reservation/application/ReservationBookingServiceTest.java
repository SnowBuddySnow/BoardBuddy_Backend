package com.boardbuddy.boardbuddyserver.reservation.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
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
        "spring.datasource.url=jdbc:h2:mem:reservation-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.jdbc.time_zone=UTC"
})
@Import({
        ReservationBookingService.class,
        CrewPermissionService.class,
        ReservationBookingServiceTest.TransactionTemplateConfig.class,
        ReservationBookingServiceTest.FixedClockConfig.class
})
class ReservationBookingServiceTest {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-06-03T03:00:00Z"),
            ZONE
    );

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

    @jakarta.annotation.Resource
    private ReservationGuestRepository reservationGuestRepository;

    @jakarta.annotation.Resource
    private ReservationBookingRepository reservationBookingRepository;

    @Test
    void openingPolicyAcceptsCurrentWindowAndRejectsBeforeOrOutsideWindow() {
        CoreCrew crew = saveCrew(20, true, DayOfWeek.WEDNESDAY, LocalTime.of(10, 0), 2, 7);
        Account account = saveMember(crew);
        LocalDate earliestOpenDate = LocalDate.of(2026, 6, 5);

        ReservationBookingResult result = reservationBookingService.reserveMember(account.getId(), crew.getId(), earliestOpenDate);

        assertThat(result.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThatThrownBy(() -> reservationBookingService.reserveMember(saveMember(crew).getId(), crew.getId(), earliestOpenDate.minusDays(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("before the current reservation window");
        assertThatThrownBy(() -> reservationBookingService.reserveMember(saveMember(crew).getId(), crew.getId(), earliestOpenDate.plusDays(8)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside the current reservation window");
    }

    @Test
    void legacyCrewWithoutOpeningPolicyAllowsCurrentPeriodWindow() {
        CoreCrew crew = saveCrew(20);
        Account account = saveMember(crew);

        ReservationBookingResult result = reservationBookingService.reserveMember(
                account.getId(),
                crew.getId(),
                LocalDate.now(FIXED_CLOCK).plusDays(7)
        );

        assertThat(result.status()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void inactiveSeasonHouseRejectsNewReservations() {
        CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Closed Season House " + SEQUENCE.incrementAndGet())
                .status(CrewStatus.ACTIVE)
                .seasonHouseActive(false)
                .dailyCapacity(20)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPin("1234")
                .crewPinHash("hashed-pin")
                .build());
        Account account = saveMember(crew);

        assertThatThrownBy(() -> reservationBookingService.reserveMember(
                account.getId(),
                crew.getId(),
                LocalDate.now(FIXED_CLOCK).plusDays(1)
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Season house is not active");
    }

    @Test
    void confirmedUntilCapacityThenWaitingWithDeterministicPositions() {
        CoreCrew crew = saveCrew(2);
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);
        Account first = saveMember(crew);
        Account second = saveMember(crew);
        Account third = saveMember(crew);
        Account fourth = saveMember(crew);

        assertThat(reservationBookingService.reserveMember(first.getId(), crew.getId(), reservationDate).status())
                .isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(reservationBookingService.reserveMember(second.getId(), crew.getId(), reservationDate).status())
                .isEqualTo(ReservationStatus.CONFIRMED);
        ReservationBookingResult thirdResult = reservationBookingService.reserveMember(third.getId(), crew.getId(), reservationDate);
        ReservationBookingResult fourthResult = reservationBookingService.reserveMember(fourth.getId(), crew.getId(), reservationDate);

        assertThat(thirdResult.status()).isEqualTo(ReservationStatus.WAITING);
        assertThat(thirdResult.waitlistPosition()).isEqualTo(1);
        assertThat(fourthResult.status()).isEqualTo(ReservationStatus.WAITING);
        assertThat(fourthResult.waitlistPosition()).isEqualTo(2);
    }

    @Test
    void unlimitedCapacityDaysConfirmDirectly() {
        CoreCrew crew = saveCrew(1, false, null, null, null, 7);
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);

        ReservationBookingResult first = reservationBookingService.reserveMember(saveMember(crew).getId(), crew.getId(), reservationDate);
        ReservationBookingResult second = reservationBookingService.reserveMember(saveMember(crew).getId(), crew.getId(), reservationDate);

        assertThat(first.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(second.status()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void duplicateActiveReservationRejectedButCanceledReservationCanBeRebooked() {
        CoreCrew crew = saveCrew(20);
        Account account = saveMember(crew);
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);
        ReservationBookingResult first = reservationBookingService.reserveMember(account.getId(), crew.getId(), reservationDate);

        assertThatThrownBy(() -> reservationBookingService.reserveMember(account.getId(), crew.getId(), reservationDate))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already has a reservation");

        reservationBookingService.cancelReservation(account.getId(), crew.getId(), first.reservationId());
        ReservationBookingResult second = reservationBookingService.reserveMember(account.getId(), crew.getId(), reservationDate);

        assertThat(second.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(second.reservationId()).isNotEqualTo(first.reservationId());
    }

    @Test
    void cancelingConfirmedReservationPromotesNextWaitingEntry() {
        CoreCrew crew = saveCrew(1);
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);
        Account confirmed = saveMember(crew);
        Account waiting = saveMember(crew);
        ReservationBookingResult confirmedResult = reservationBookingService.reserveMember(confirmed.getId(), crew.getId(), reservationDate);
        ReservationBookingResult waitingResult = reservationBookingService.reserveMember(waiting.getId(), crew.getId(), reservationDate);

        reservationBookingService.cancelReservation(confirmed.getId(), crew.getId(), confirmedResult.reservationId());

        ReservationDayView view = reservationBookingService.getReservationDay(confirmed.getId(), crew.getId(), reservationDate);
        assertThat(view.confirmedCount()).isEqualTo(1);
        assertThat(view.waitingCount()).isZero();
        assertThat(view.reservations()).anySatisfy(reservation -> {
            assertThat(reservation.reservationId()).isEqualTo(waitingResult.reservationId());
            assertThat(reservation.status()).isEqualTo(ReservationStatus.CONFIRMED);
            assertThat(reservation.waitlistPosition()).isNull();
        });
    }

    @Test
    void cancelingWaitingReservationDoesNotAffectConfirmedCount() {
        CoreCrew crew = saveCrew(1);
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);
        Account confirmed = saveMember(crew);
        Account waiting = saveMember(crew);
        reservationBookingService.reserveMember(confirmed.getId(), crew.getId(), reservationDate);
        ReservationBookingResult waitingResult = reservationBookingService.reserveMember(waiting.getId(), crew.getId(), reservationDate);

        reservationBookingService.cancelReservation(waiting.getId(), crew.getId(), waitingResult.reservationId());

        ReservationDayView view = reservationBookingService.getReservationDay(confirmed.getId(), crew.getId(), reservationDate);
        assertThat(view.confirmedCount()).isEqualTo(1);
        assertThat(view.waitingCount()).isZero();
    }

    @Test
    void guestDuplicateBehaviorUsesGuestIdentitySeparatelyFromRequester() {
        CoreCrew crew = saveCrew(20);
        Account requester = saveMember(crew);
        ReservationGuest guest = saveGuest("Guest A", "010-0000-0001");
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);
        ReservationBookingResult first = reservationBookingService.reserveGuest(
                requester.getId(),
                crew.getId(),
                reservationDate,
                guest.getId()
        );

        assertThat(first.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThatThrownBy(() -> reservationBookingService.reserveGuest(
                requester.getId(),
                crew.getId(),
                reservationDate,
                guest.getId()
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Guest already has a reservation");
    }

    @Test
    void listAndPrepareReservationDaysExposeConfirmedAndWaitingState() {
        CoreCrew crew = saveCrew(1);
        Account account = saveMember(crew);
        LocalDate from = LocalDate.now(FIXED_CLOCK).plusDays(3);
        LocalDate to = from.plusDays(1);

        List<ReservationDayView> prepared = reservationBookingService.prepareReservationDays(account.getId(), crew.getId(), from, to);
        reservationBookingService.reserveMember(account.getId(), crew.getId(), from);
        reservationBookingService.reserveMember(saveMember(crew).getId(), crew.getId(), from);
        List<ReservationDayView> listed = reservationBookingService.listReservationDays(account.getId(), crew.getId(), from, to);

        assertThat(prepared).hasSize(2);
        assertThat(listed).hasSize(2);
        assertThat(listed.get(0).confirmedCount()).isEqualTo(1);
        assertThat(listed.get(0).waitingCount()).isEqualTo(1);
    }

    @Test
    void reservationManagementDetailsAreNullableAndVisibleOnlyToManagers() {
        CoreCrew crew = saveCrew(20);
        Account member = saveMember(crew);
        Account manager = saveMember(crew, CrewRole.CREW_MANAGER);
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3);
        ReservationBookingResult result = reservationBookingService.reserveMember(member.getId(), crew.getId(), reservationDate);

        var updated = reservationBookingService.updateReservationManagementDetails(
                manager.getId(), crew.getId(), result.reservationId(), PaymentStatus.PAID, "입금 확인"
        );

        assertThat(updated.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(updated.getManagerMemo()).isEqualTo("입금 확인");
        ReservationDayView managerView = reservationBookingService.getReservationDay(manager.getId(), crew.getId(), reservationDate);
        assertThat(managerView.canManageReservations()).isTrue();
        assertThat(managerView.reservations()).singleElement().satisfies(reservation -> {
            assertThat(reservation.paymentStatus()).isEqualTo(PaymentStatus.PAID);
            assertThat(reservation.managerMemo()).isEqualTo("입금 확인");
        });

        ReservationDayView memberView = reservationBookingService.getReservationDay(member.getId(), crew.getId(), reservationDate);
        assertThat(memberView.canManageReservations()).isFalse();
        assertThat(memberView.reservations()).singleElement().satisfies(reservation -> {
            assertThat(reservation.paymentStatus()).isNull();
            assertThat(reservation.managerMemo()).isNull();
        });
        assertThatThrownBy(() -> reservationBookingService.updateReservationManagementDetails(
                member.getId(), crew.getId(), result.reservationId(), PaymentStatus.UNPAID, null
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("crew manager role");

        reservationBookingService.updateReservationManagementDetails(manager.getId(), crew.getId(), result.reservationId(), null, null);
        var cleared = reservationBookingRepository.findById(result.reservationId()).orElseThrow();
        assertThat(cleared.getPaymentStatus()).isNull();
        assertThat(cleared.getManagerMemo()).isNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentMemberReservationsUseOptimisticLockingWithoutOversellingCapacity() throws Exception {
        int requestCount = 80;
        int capacity = 20;
        LocalDate reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(5);
        CoreCrew crew = saveCrew(capacity);
        reservationDayRepository.saveAndFlush(ReservationDay.builder()
                .crew(crew)
                .reservationDate(reservationDate)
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
    }

    private CoreCrew saveCrew(int dailyCapacity) {
        return saveCrew(dailyCapacity, true, null, null, null, 7);
    }

    private CoreCrew saveCrew(
            int dailyCapacity,
            boolean capacityLimited,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            int reservationPeriodLimitDays
    ) {
        return crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Snow Club " + SEQUENCE.incrementAndGet())
                .status(CrewStatus.ACTIVE)
                .reservationOpenDay(reservationOpenDay)
                .reservationOpenTime(reservationOpenTime)
                .reservationOpenOffsetDays(reservationOpenOffsetDays)
                .dailyCapacity(dailyCapacity)
                .capacityLimited(capacityLimited)
                .reservationPeriodLimitDays(reservationPeriodLimitDays)
                .crewPin("1234")
                .crewPinHash("hashed-pin")
                .build());
    }

    private Account saveMember(CoreCrew crew) {
        return saveMember(crew, CrewRole.CREW_MEMBER);
    }

    private Account saveMember(CoreCrew crew, CrewRole role) {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                .account(account)
                .crew(crew)
                .role(role)
                .status(CrewMembershipStatus.ACTIVE)
                .joinedAt(LocalDateTime.now(FIXED_CLOCK))
                .build());
        return account;
    }

    private ReservationGuest saveGuest(String name, String phoneNumber) {
        return reservationGuestRepository.saveAndFlush(ReservationGuest.builder()
                .name(name + " " + SEQUENCE.incrementAndGet())
                .phoneNumber(phoneNumber)
                .build());
    }

    @TestConfiguration
    static class TransactionTemplateConfig {

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }
    }

    @TestConfiguration
    static class FixedClockConfig {

        @Bean
        Clock clock() {
            return FIXED_CLOCK;
        }
    }
}
