package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CoreCrew;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewMembershipStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationBooking;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationDay;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationGuest;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationStatus;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.CoreCrewRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.CrewMembershipRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.ReservationBookingRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.ReservationDayRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.ReservationGuestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;

@Service
@RequiredArgsConstructor
public class ReservationBookingService {

    private static final int MAX_OPTIMISTIC_RETRIES = 200;

    private final AccountRepository accountRepository;
    private final CoreCrewRepository crewRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final ReservationDayRepository reservationDayRepository;
    private final ReservationBookingRepository reservationBookingRepository;
    private final ReservationGuestRepository reservationGuestRepository;
    private final TransactionTemplate transactionTemplate;

    public ReservationBookingResult reserveMember(Long accountId, Long crewId, LocalDate reservationDate) {
        return reserveWithRetry(accountId, crewId, reservationDate, null);
    }

    public ReservationBookingResult reserveGuest(Long requesterAccountId, Long crewId, LocalDate reservationDate, Long guestId) {
        return reserveWithRetry(requesterAccountId, crewId, reservationDate, guestId);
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
        Account requester = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new IllegalArgumentException("Crew not found: " + crewId));

        validateBookableMember(requester, crew);
        ReservationDay reservationDay = findOrCreateReservationDay(crew, reservationDate);
        ReservationGuest guest = guestId == null ? null : reservationGuestRepository.findById(guestId)
                .orElseThrow(() -> new IllegalArgumentException("Guest not found: " + guestId));

        if (guest == null && reservationBookingRepository.existsByReservationDayAndParticipantAccount(reservationDay, requester)) {
            throw new IllegalStateException("Account already has a reservation for this day");
        }
        if (guest != null && reservationBookingRepository.existsByReservationDayAndGuest(reservationDay, guest)) {
            throw new IllegalStateException("Guest already has a reservation for this day");
        }

        long confirmedCount = reservationBookingRepository.countByReservationDayAndStatus(
                reservationDay,
                ReservationStatus.CONFIRMED
        );
        ReservationStatus reservationStatus = reservationDay.getCapacityLimited()
                && confirmedCount >= reservationDay.getCapacity()
                ? ReservationStatus.WAITING
                : ReservationStatus.CONFIRMED;

        reservationDay.touchForOptimisticLock();
        reservationDayRepository.saveAndFlush(reservationDay);

        ReservationBooking booking = ReservationBooking.builder()
                .reservationDay(reservationDay)
                .participantAccount(guest == null ? requester : null)
                .guest(guest)
                .requestedByAccount(requester)
                .status(reservationStatus)
                .teachingRequested(false)
                .build();

        ReservationBooking savedBooking = reservationBookingRepository.saveAndFlush(booking);
        return new ReservationBookingResult(savedBooking.getId(), savedBooking.getStatus(), attempt);
    }

    private ReservationDay findOrCreateReservationDay(CoreCrew crew, LocalDate reservationDate) {
        return reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate)
                .orElseGet(() -> reservationDayRepository.saveAndFlush(ReservationDay.builder()
                        .crew(crew)
                        .reservationDate(reservationDate)
                        .capacityLimited(crew.getCapacityLimited())
                        .capacity(crew.getDailyCapacity())
                        .build()));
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
}
