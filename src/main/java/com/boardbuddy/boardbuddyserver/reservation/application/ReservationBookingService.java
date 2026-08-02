package com.boardbuddy.boardbuddyserver.reservation.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ReservationBookingService {

    private static final int MAX_OPTIMISTIC_RETRIES = 200;

    private final AccountRepository accountRepository;
    private final CoreCrewRepository crewRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final CrewPermissionService crewPermissionService;
    private final ReservationBookingRepository reservationBookingRepository;
    private final ReservationDayRepository reservationDayRepository;
    private final ReservationGuestRepository reservationGuestRepository;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public ReservationBookingResult reserveMember(Long accountId, Long crewId, LocalDate reservationDate) {
        return reserveWithRetry(accountId, crewId, reservationDate, null);
    }

    public ReservationBookingResult reserveGuest(Long requesterAccountId, Long crewId, LocalDate reservationDate, Long guestId) {
        return reserveWithRetry(requesterAccountId, crewId, reservationDate, guestId);
    }

    public ReservationBookingResult cancelReservation(Long accountId, Long crewId, Long reservationId) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_OPTIMISTIC_RETRIES; attempt++) {
            try {
                int currentAttempt = attempt;
                return transactionTemplate.execute(status -> cancelOnce(accountId, crewId, reservationId, currentAttempt));
            } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException | TransactionSystemException ex) {
                lastFailure = ex;
            }
        }
        throw new IllegalStateException("Reservation cancellation contention remained after retries", lastFailure);
    }

    @Transactional(readOnly = true)
    public ReservationDayView getReservationDay(Long accountId, Long crewId, LocalDate reservationDate) {
        Account requester = findAccount(accountId);
        CoreCrew crew = findCrew(crewId);
        validateBookableMember(requester, crew);
        ReservationDay reservationDay = reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate)
                .orElseThrow(() -> new IllegalArgumentException("Reservation day not found: " + reservationDate));
        return ReservationDayView.from(reservationDay, canManageReservations(requester, crew));
    }

    @Transactional(readOnly = true)
    public List<ReservationDayView> listReservationDays(Long accountId, Long crewId, LocalDate from, LocalDate to) {
        Account requester = findAccount(accountId);
        CoreCrew crew = findCrew(crewId);
        validateBookableMember(requester, crew);
        validateSeasonHouseActive(crew);
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must be on or before to");
        }
        return reservationDayRepository.findByCrewAndReservationDateBetweenOrderByReservationDateAsc(crew, from, to).stream()
                .map(day -> ReservationDayView.from(day, canManageReservations(requester, crew)))
                .toList();
    }

    @Transactional
    public ReservationBooking updateReservationManagementDetails(
            Long accountId,
            Long crewId,
            Long reservationId,
            PaymentStatus paymentStatus,
            String managerMemo
    ) {
        Account requester = findAccount(accountId);
        CoreCrew crew = findCrew(crewId);
        if (!canManageReservations(requester, crew)) {
            throw new IllegalStateException("Reservation management requires a crew manager role");
        }
        ReservationBooking booking = reservationBookingRepository.findById(reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Reservation not found: " + reservationId));
        if (!booking.getReservationDay().getCrew().getId().equals(crewId)) {
            throw new IllegalArgumentException("Reservation does not belong to this crew");
        }
        booking.updateManagementDetails(paymentStatus, managerMemo);
        return reservationBookingRepository.save(booking);
    }

    @Transactional
    public ReservationBooking updateTeachingRequest(
            Long accountId,
            Long crewId,
            Long reservationId,
            boolean requested
    ) {
        ReservationBooking booking = reservationBookingRepository.findById(reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Reservation not found: " + reservationId));
        if (!booking.getReservationDay().getCrew().getId().equals(crewId)) {
            throw new IllegalArgumentException("Reservation does not belong to this crew");
        }
        if (booking.getParticipantAccount() == null
                || !booking.getParticipantAccount().getId().equals(accountId)) {
            throw new IllegalStateException("Only the reservation participant can change teaching");
        }
        booking.setTeachingRequested(requested);
        return reservationBookingRepository.save(booking);
    }

    @Transactional
    public List<ReservationDayView> prepareReservationDays(Long accountId, Long crewId, LocalDate from, LocalDate to) {
        Account requester = findAccount(accountId);
        CoreCrew crew = findCrew(crewId);
        validateBookableMember(requester, crew);
        validateSeasonHouseActive(crew);
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must be on or before to");
        }
        LocalDate cursor = from;
        while (!cursor.isAfter(to)) {
            findOrCreateReservationDay(crew, cursor);
            cursor = cursor.plusDays(1);
        }
        return listReservationDays(accountId, crewId, from, to);
    }

    private ReservationBookingResult reserveWithRetry(Long accountId, Long crewId, LocalDate reservationDate, Long guestId) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_OPTIMISTIC_RETRIES; attempt++) {
            try {
                int currentAttempt = attempt;
                return transactionTemplate.execute(status -> reserveOnce(accountId, crewId, reservationDate, guestId, currentAttempt));
            } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException | TransactionSystemException ex) {
                lastFailure = ex;
            }
        }
        throw new IllegalStateException("Reservation contention remained after retries", lastFailure);
    }

    private ReservationBookingResult reserveOnce(
            Long accountId,
            Long crewId,
            LocalDate reservationDate,
            Long guestId,
            int attempt
    ) {
        Account requester = findAccount(accountId);
        CoreCrew crew = findCrew(crewId);

        validateBookableMember(requester, crew);
        validateSeasonHouseActive(crew);
        validateReservationWindow(crew, reservationDate);
        ReservationDay reservationDay = findOrCreateReservationDay(crew, reservationDate);
        ReservationGuest guest = guestId == null ? null : reservationGuestRepository.findById(guestId)
                .orElseThrow(() -> new IllegalArgumentException("Guest not found: " + guestId));

        ReservationBooking booking = reservationDay.createBooking(requester, guest == null ? requester : null, guest);

        reservationDayRepository.saveAndFlush(reservationDay);
        ReservationBooking persistedBooking = findPersistedActiveBooking(reservationDay, requester, guest, booking);
        return new ReservationBookingResult(
                persistedBooking.getId(),
                persistedBooking.getPublicCode(),
                persistedBooking.getStatus(),
                persistedBooking.getWaitlistPosition(),
                attempt
        );
    }

    private ReservationBookingResult cancelOnce(Long accountId, Long crewId, Long reservationId, int attempt) {
        Account requester = findAccount(accountId);
        CoreCrew crew = findCrew(crewId);
        validateBookableMember(requester, crew);

        ReservationDay reservationDay = reservationDayRepository.findByBookingId(reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Reservation not found: " + reservationId));
        if (!reservationDay.getCrew().getId().equals(crew.getId())) {
            throw new IllegalArgumentException("Reservation does not belong to crew: " + crewId);
        }

        ReservationBooking canceled = reservationDay.cancelBooking(reservationId, requester);
        reservationDayRepository.saveAndFlush(reservationDay);
        return new ReservationBookingResult(
                canceled.getId(), canceled.getPublicCode(), canceled.getStatus(), canceled.getWaitlistPosition(), attempt
        );
    }

    private ReservationBooking findPersistedActiveBooking(
            ReservationDay reservationDay,
            Account requester,
            ReservationGuest guest,
            ReservationBooking fallback
    ) {
        if (guest != null) {
            return reservationBookingRepository.findByReservationDayAndGuestAndStatusNot(
                    reservationDay,
                    guest,
                    ReservationStatus.CANCELED
            ).orElse(fallback);
        }
        return reservationBookingRepository.findByReservationDayAndParticipantAccountAndStatusNot(
                reservationDay,
                requester,
                ReservationStatus.CANCELED
        ).orElse(fallback);
    }

    private ReservationDay findOrCreateReservationDay(CoreCrew crew, LocalDate reservationDate) {
        return reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate)
                .orElseGet(() -> reservationDayRepository.saveAndFlush(ReservationDay.builder()
                        .crew(crew)
                        .reservationDate(reservationDate)
                        .build()));
    }

    private Account findAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private CoreCrew findCrew(Long crewId) {
        return crewRepository.findById(crewId)
                .orElseThrow(() -> new IllegalArgumentException("Crew not found: " + crewId));
    }

    private void validateBookableMember(Account account, CoreCrew crew) {
        if (!account.isActive()) {
            throw new IllegalStateException("Only active accounts can reserve");
        }
        if (!crew.isActive()) {
            throw new IllegalStateException("Crew is not active");
        }
        boolean activeMember = crewMembershipRepository.existsByAccountAndCrewAndStatus(
                account,
                crew,
                CrewMembershipStatus.ACTIVE
        );
        if (!activeMember) {
            throw new IllegalStateException("Account is not an active crew member");
        }
    }

    private void validateSeasonHouseActive(CoreCrew crew) {
        if (!crew.isSeasonHouseActive()) {
            throw new IllegalStateException("Season house is not active");
        }
    }

    private boolean canManageReservations(Account account, CoreCrew crew) {
        if (account.isPlatformAdmin()) {
            return true;
        }
        return crewPermissionService.canManageReservations(account, crew);
    }

    private void validateReservationWindow(CoreCrew crew, LocalDate reservationDate) {
        LocalDateTime now = LocalDateTime.now(clock);
        ReservationWindow window = currentReservationWindow(crew, now);
        if (reservationDate.isBefore(window.earliestReservationDate())) {
            throw new IllegalStateException("Reservation date is before the current reservation window");
        }
        if (reservationDate.isAfter(window.latestReservationDate())) {
            throw new IllegalStateException("Reservation date is outside the current reservation window");
        }
    }

    private ReservationWindow currentReservationWindow(CoreCrew crew, LocalDateTime now) {
        int offsetDays = crew.getReservationOpenOffsetDays() == null ? 0 : crew.getReservationOpenOffsetDays();
        int periodLimitDays = crew.getReservationPeriodLimitDays() == null ? 0 : crew.getReservationPeriodLimitDays();

        if (crew.getReservationOpenDay() == null || crew.getReservationOpenTime() == null) {
            LocalDate earliest = now.toLocalDate();
            LocalDate latest = periodLimitDays <= 0 ? LocalDate.MAX : earliest.plusDays(periodLimitDays);
            return new ReservationWindow(earliest, latest);
        }

        LocalDate openDate = mostRecentOpenDate(crew.getReservationOpenDay(), now);
        LocalDateTime openAt = openDate.atTime(crew.getReservationOpenTime());
        if (openAt.isAfter(now)) {
            openDate = openDate.minusWeeks(1);
        }

        LocalDate earliest = openDate.plusDays(offsetDays);
        LocalDate latest = periodLimitDays <= 0 ? LocalDate.MAX : earliest.plusDays(periodLimitDays);
        return new ReservationWindow(earliest, latest);
    }

    private LocalDate mostRecentOpenDate(DayOfWeek openDay, LocalDateTime now) {
        int daysSinceOpenDay = Math.floorMod(now.getDayOfWeek().getValue() - openDay.getValue(), 7);
        return now.toLocalDate().minusDays(daysSinceOpenDay);
    }

    private record ReservationWindow(
            LocalDate earliestReservationDate,
            LocalDate latestReservationDate
    ) {
    }
}
