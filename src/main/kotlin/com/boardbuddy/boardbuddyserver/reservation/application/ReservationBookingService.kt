package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionSystemException
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

@Service
class ReservationBookingService(
    private val accountRepository: AccountRepository,
    private val crewRepository: CoreCrewRepository,
    private val crewMembershipRepository: CrewMembershipRepository,
    private val crewPermissionService: CrewPermissionService,
    private val reservationBookingRepository: ReservationBookingRepository,
    private val reservationDayRepository: ReservationDayRepository,
    private val reservationGuestRepository: ReservationGuestRepository,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
    private val profiles: com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository,
    private val passes: SeasonPassService,
    private val stayNotifications: StayNotificationService
) {
    private val bookingTransactions = TransactionTemplate(transactionTemplate.transactionManager!!).apply {
        isolationLevel = org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED
    }

    fun reserveMember(accountId: Long, crewId: Long, reservationDate: LocalDate, stayPolicyVersion: Int? = null): ReservationBookingResult {
        require(stayPolicyVersion == SeasonPassService.STAY_POLICY_VERSION) { "숙박일 안내에 동의한 후 예약해 주세요." }
        return reserveWithRetry(accountId, crewId, reservationDate, null)
    }

    fun reserveGuest(requesterAccountId: Long, crewId: Long, reservationDate: LocalDate, guestId: Long?, stayPolicyVersion: Int? = null): ReservationBookingResult {
        require(stayPolicyVersion == SeasonPassService.STAY_POLICY_VERSION) { "숙박일 안내에 동의한 후 예약해 주세요." }
        return reserveWithRetry(requesterAccountId, crewId, reservationDate, guestId)
    }

    fun cancelReservation(accountId: Long, crewId: Long, reservationId: Long): ReservationBookingResult {
        var lastFailure: RuntimeException? = null
        for (attempt in 1..MAX_CONTENTION_RETRIES) {
            try {
                return bookingTransactions.execute { cancelOnce(accountId, crewId, reservationId, attempt) }!!
            } catch (ex: ObjectOptimisticLockingFailureException) {
                lastFailure = ex
            } catch (ex: DataIntegrityViolationException) {
                lastFailure = ex
            } catch (ex: TransactionSystemException) {
                lastFailure = ex
            } catch (ex: PessimisticLockingFailureException) {
                lastFailure = ex
            }
            // The failed transaction has ended. Stagger contenders before opening another one.
            if (attempt < MAX_CONTENTION_RETRIES) pauseBeforeRetry(attempt)
        }
        throw IllegalStateException("Reservation cancellation contention remained after retries", lastFailure)
    }

    fun reconcileWaitingDay(dayId: Long) {
        bookingTransactions.execute {
            val day = reservationDayRepository.findById(dayId).orElse(null) ?: return@execute
            if (!day.crew.seasonHouseActive || day.reservationDate < LocalDate.now(clock)) return@execute
            val promoted = day.promoteAvailable { candidate ->
                candidate.participantAccount?.let { passes.canConfirm(day.crew.id!!, it.id!!, day.reservationDate) } ?: true
            }
            reservationDayRepository.saveAndFlush(day)
            promoted.forEach { stayNotifications.enqueue(it, true) }
        }
    }

    @Transactional(readOnly = true)
    fun getReservationDay(accountId: Long, crewId: Long, reservationDate: LocalDate): ReservationDayView {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)
        val reservationDay = reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate).orElse(null)
        val availability = availability(crew, reservationDate)
        val view = (reservationDay?.let { ReservationDayView.from(it, canManageReservations(requester, crew)) }
            ?: ReservationDayView(null, crew.id, reservationDate, crew.capacityLimited, crew.dailyCapacity, 0, 0, canManageReservations(requester, crew), emptyList()))
            .copy(bookable = availability.first, opensAt = availability.second, unavailableReason = availability.third)
        val ids = view.reservations.mapNotNull { it.participantAccountId }
        val roles = if (ids.isEmpty()) emptyMap() else crewMembershipRepository
            .findAllByCrewIdAndAccountIdInAndStatus(crewId, ids, CrewMembershipStatus.ACTIVE)
            .associate { it.account.id to it.role.name }
        val names = if (ids.isEmpty()) emptyMap() else profiles.findByAccountIdIn(ids).associate { it.accountId to it.displayName }
        return view.copy(reservations = view.reservations.map { it.copy(memberRole = roles[it.participantAccountId], participantName = it.participantName ?: names[it.participantAccountId]) })
    }

    @Transactional(readOnly = true)
    fun listReservationDays(accountId: Long, crewId: Long, from: LocalDate, to: LocalDate): List<ReservationDayView> {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)
        validateSeasonHouseActive(crew)
        if (from.isAfter(to)) {
            throw IllegalArgumentException("from must be on or before to")
        }
        return reservationDayRepository.findByCrewAndReservationDateBetweenOrderByReservationDateAsc(crew, from, to)
            .map { day -> ReservationDayView.from(day, canManageReservations(requester, crew)) }
    }

    @Transactional
    fun updateReservationManagementDetails(
        accountId: Long,
        crewId: Long,
        reservationId: Long,
        paymentStatus: PaymentStatus?,
        managerMemo: String?
    ): ReservationBooking {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        if (!canManageReservations(requester, crew)) {
            throw IllegalStateException("Reservation management requires a crew manager role")
        }
        val booking = reservationBookingRepository.findById(reservationId)
            .orElseThrow { IllegalArgumentException("Reservation not found: $reservationId") }
        if (booking.reservationDay.crew.id != crewId) {
            throw IllegalArgumentException("Reservation does not belong to this crew")
        }
        require(booking.guest != null || paymentStatus == booking.paymentStatus) { "입금 여부는 게스트 예약에서만 변경할 수 있습니다." }
        booking.updateManagementDetails(paymentStatus, managerMemo)
        return reservationBookingRepository.save(booking)
    }

    @Transactional
    fun updateTeachingRequest(
        accountId: Long,
        crewId: Long,
        reservationId: Long,
        requested: Boolean
    ): ReservationBooking {
        val booking = reservationBookingRepository.findById(reservationId)
            .orElseThrow { IllegalArgumentException("Reservation not found: $reservationId") }
        if (booking.reservationDay.crew.id != crewId) {
            throw IllegalArgumentException("Reservation does not belong to this crew")
        }
        if (booking.participantAccount == null || booking.participantAccount!!.id != accountId) {
            throw IllegalStateException("Only the reservation participant can change teaching")
        }
        validateBookableMember(findAccount(accountId), booking.reservationDay.crew)
        if (requested) validateSeasonHouseActive(booking.reservationDay.crew)
        if (requested && (!booking.reservationDay.crew.teachingEnabled || booking.status != ReservationStatus.CONFIRMED)) {
            throw IllegalStateException("Teaching requires an enabled crew and a confirmed reservation")
        }
        booking.updateTeachingRequested(requested)
        return reservationBookingRepository.save(booking)
    }

    @Transactional
    fun prepareReservationDays(accountId: Long, crewId: Long, from: LocalDate, to: LocalDate): List<ReservationDayView> {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)
        validateSeasonHouseActive(crew)
        if (from.isAfter(to)) {
            throw IllegalArgumentException("from must be on or before to")
        }
        var cursor = from
        while (!cursor.isAfter(to)) {
            findOrCreateReservationDay(crew, cursor)
            cursor = cursor.plusDays(1)
        }
        return listReservationDays(accountId, crewId, from, to)
    }

    private fun reserveWithRetry(accountId: Long, crewId: Long, reservationDate: LocalDate, guestId: Long?): ReservationBookingResult {
        var lastFailure: RuntimeException? = null
        for (attempt in 1..MAX_CONTENTION_RETRIES) {
            try {
                return bookingTransactions.execute { reserveOnce(accountId, crewId, reservationDate, guestId, attempt) }!!
            } catch (ex: ObjectOptimisticLockingFailureException) {
                lastFailure = ex
            } catch (ex: DataIntegrityViolationException) {
                lastFailure = ex
            } catch (ex: TransactionSystemException) {
                lastFailure = ex
            } catch (ex: PessimisticLockingFailureException) {
                lastFailure = ex
            }
            // The failed transaction has ended. Stagger contenders before opening another one.
            if (attempt < MAX_CONTENTION_RETRIES) pauseBeforeRetry(attempt)
        }
        throw IllegalStateException("Reservation contention remained after retries", lastFailure)
    }

    private fun pauseBeforeRetry(attempt: Int) {
        try {
            Thread.sleep(minOf(20L, attempt * 2L) + java.util.concurrent.ThreadLocalRandom.current().nextLong(1, 6))
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Reservation retry interrupted", interrupted)
        }
    }

    private fun reserveOnce(
        accountId: Long,
        crewId: Long,
        reservationDate: LocalDate,
        guestId: Long?,
        attempt: Int
    ): ReservationBookingResult {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)

        validateBookableMember(requester, crew)
        validateSeasonHouseActive(crew)
        if (guestId != null && !crew.seasonHouseGuestEnabled) {
            throw IllegalStateException("시즌방 게스트 예약이 비활성화된 크루입니다.")
        }
        validateReservationWindow(crew, reservationDate)
        // Serialize a member's quota across concurrent bookings for different nights.
        if (guestId == null) crewMembershipRepository.lockActiveMember(crewId, accountId).orElseThrow()
        val reservationDay = findOrCreateReservationDay(crew, reservationDate)
        val guest = if (guestId == null) null else reservationGuestRepository.findById(guestId)
            .orElseThrow { IllegalArgumentException("Guest not found: $guestId") }

        val earlierPromotions = reservationDay.promoteAvailable { candidate ->
            candidate.participantAccount?.let { passes.canConfirm(crewId, it.id!!, reservationDate) } ?: true
        }
        if (guest == null && (!crew.capacityLimited || reservationDay.confirmedCount() < crew.dailyCapacity)
            && !passes.canConfirm(crewId, accountId, reservationDate)) {
            throw IllegalStateException("이용권 잔여 박수 또는 이용 기간을 확인해 주세요.")
        }
        val booking = reservationDay.createBooking(requester, if (guest == null) requester else null, guest)

        booking.stayPolicyVersion = SeasonPassService.STAY_POLICY_VERSION
        booking.stayPolicyAcceptedAt = LocalDateTime.now(clock)
        reservationDayRepository.saveAndFlush(reservationDay)
        val persistedBooking = findPersistedActiveBooking(reservationDay, requester, guest, booking)
        earlierPromotions.forEach { stayNotifications.enqueue(it, true) }
        if (persistedBooking.isConfirmed()) stayNotifications.enqueue(persistedBooking)
        return ReservationBookingResult(
            persistedBooking.id,
            persistedBooking.publicCode,
            persistedBooking.status,
            persistedBooking.waitlistPosition,
            attempt
        )
    }

    private fun cancelOnce(accountId: Long, crewId: Long, reservationId: Long, attempt: Int): ReservationBookingResult {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)

        val reservationDay = reservationDayRepository.findByBookingId(reservationId)
            .orElseThrow { IllegalArgumentException("Reservation not found: $reservationId") }
        if (reservationDay.crew.id != crew.id) {
            throw IllegalArgumentException("Reservation does not belong to crew: $crewId")
        }

        require(!reservationDay.reservationDate.isBefore(java.time.LocalDate.now(clock))) { "지난 숙박 예약은 운영진에게 문의해 주세요." }
        val before = reservationDay.bookings.filter { it.isWaiting() }.mapNotNull { it.id }.toSet()
        val canceled = reservationDay.cancelBooking(reservationId, requester) { candidate ->
            candidate.participantAccount?.let { passes.canConfirm(crewId, it.id!!, reservationDay.reservationDate) } ?: true
        }
        reservationDayRepository.saveAndFlush(reservationDay)
        reservationDay.bookings.filter { it.id in before && it.isConfirmed() }.forEach { stayNotifications.enqueue(it, true) }
        return ReservationBookingResult(
            canceled.id,
            canceled.publicCode,
            canceled.status,
            canceled.waitlistPosition,
            attempt
        )
    }

    private fun findPersistedActiveBooking(
        reservationDay: ReservationDay,
        requester: Account,
        guest: ReservationGuest?,
        fallback: ReservationBooking
    ): ReservationBooking {
        if (guest != null) {
            return reservationBookingRepository.findByReservationDayAndGuestAndStatusNot(
                reservationDay,
                guest,
                ReservationStatus.CANCELED
            ).orElse(fallback)
        }
        return reservationBookingRepository.findByReservationDayAndParticipantAccountAndStatusNot(
            reservationDay,
            requester,
            ReservationStatus.CANCELED
        ).orElse(fallback)
    }

    private fun findOrCreateReservationDay(crew: CoreCrew, reservationDate: LocalDate): ReservationDay {
        return reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate)
            .orElseGet {
                reservationDayRepository.saveAndFlush(
                    ReservationDay(
                        crew = crew,
                        reservationDate = reservationDate
                    )
                )
            }
    }

    private fun findAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
    }

    private fun findCrew(crewId: Long): CoreCrew {
        return crewRepository.findById(crewId)
            .orElseThrow { IllegalArgumentException("Crew not found: $crewId") }
    }

    private fun validateBookableMember(account: Account, crew: CoreCrew) {
        if (!account.isActive()) {
            throw IllegalStateException("Only active accounts can reserve")
        }
        if (!crew.isActive()) {
            throw IllegalStateException("Crew is not active")
        }
        val activeMember = crewMembershipRepository.existsByAccountAndCrewAndStatus(
            account,
            crew,
            CrewMembershipStatus.ACTIVE
        )
        if (!activeMember) {
            throw IllegalStateException("Account is not an active crew member")
        }
    }

    private fun validateSeasonHouseActive(crew: CoreCrew) {
        if (!crew.seasonHouseActive) {
            throw IllegalStateException("Season house is not active")
        }
    }

    private fun canManageReservations(account: Account, crew: CoreCrew): Boolean {
        if (account.isPlatformAdmin) {
            return true
        }
        return crewPermissionService.canManageReservations(account, crew)
    }

    private fun validateReservationWindow(crew: CoreCrew, reservationDate: LocalDate) {
        val now = LocalDateTime.now(clock)
        if (reservationDate.isBefore(now.toLocalDate())) throw IllegalStateException("Reservation date is in the past")
        val window = currentReservationWindow(crew, now)
        if (reservationDate.isBefore(window.earliestReservationDate)) {
            throw IllegalStateException("Reservation date is before the current reservation window")
        }
        if (reservationDate.isAfter(window.latestReservationDate)) {
            throw IllegalStateException("Reservation date is outside the current reservation window")
        }
    }

    private fun availability(crew: CoreCrew, date: LocalDate): Triple<Boolean, LocalDateTime?, String?> {
        val now = LocalDateTime.now(clock)
        if (!crew.seasonHouseActive) return Triple(false, null, "CREW_CLOSED")
        if (date.isBefore(now.toLocalDate())) return Triple(false, null, "PAST_DATE")
        val window = currentReservationWindow(crew, now)
        if (!date.isBefore(window.earliestReservationDate) && !date.isAfter(window.latestReservationDate)) return Triple(true, null, null)
        val span = crew.reservationWindowDays?.let { if (it == 0) 0 else it - 1 } ?: (crew.reservationPeriodLimitDays ?: 0)
        val day = crew.reservationOpenDay
        val time = crew.reservationOpenTime
        if (day == null || time == null) return Triple(false, date.minusDays(span.toLong()).atStartOfDay(), "NOT_OPEN_YET")
        var candidate = date.minusDays((crew.reservationOpenOffsetDays ?: 0).toLong() + span)
            .with(java.time.temporal.TemporalAdjusters.nextOrSame(day)).atTime(time)
        if (!candidate.isAfter(now)) candidate = mostRecentOpenDate(day, now).atTime(time).let { if (it.isAfter(now)) it else it.plusWeeks(1) }
        val first = candidate.toLocalDate().plusDays((crew.reservationOpenOffsetDays ?: 0).toLong())
        return if (!date.isBefore(first) && !date.isAfter(first.plusDays(span.toLong()))) Triple(false, candidate, "NOT_OPEN_YET") else Triple(false, null, "OUTSIDE_WINDOW")
    }

    private fun currentReservationWindow(crew: CoreCrew, now: LocalDateTime): ReservationWindow {
        val offsetDays = crew.reservationOpenOffsetDays ?: 0
        val periodLimitDays = crew.reservationWindowDays?.let { if (it == 0) 0 else it - 1 } ?: (crew.reservationPeriodLimitDays ?: 0)

        if (crew.reservationOpenDay == null || crew.reservationOpenTime == null) {
            val earliest = now.toLocalDate()
            val latest = if (crew.reservationWindowDays == 0 || (crew.reservationWindowDays == null && periodLimitDays <= 0)) LocalDate.MAX else earliest.plusDays(periodLimitDays.toLong())
            return ReservationWindow(earliest, latest)
        }

        var openDate = mostRecentOpenDate(crew.reservationOpenDay!!, now)
        val openAt = openDate.atTime(crew.reservationOpenTime)
        if (openAt.isAfter(now)) {
            openDate = openDate.minusWeeks(1)
        }

        val earliest = openDate.plusDays(offsetDays.toLong())
        val latest = if (crew.reservationWindowDays == 0 || (crew.reservationWindowDays == null && periodLimitDays <= 0)) LocalDate.MAX else earliest.plusDays(periodLimitDays.toLong())
        return ReservationWindow(earliest, latest)
    }

    private fun mostRecentOpenDate(openDay: DayOfWeek, now: LocalDateTime): LocalDate {
        val daysSinceOpenDay = Math.floorMod(now.dayOfWeek.value - openDay.value, 7)
        return now.toLocalDate().minusDays(daysSinceOpenDay.toLong())
    }

    private data class ReservationWindow(
        val earliestReservationDate: LocalDate,
        val latestReservationDate: LocalDate
    )

    companion object {
        private const val MAX_CONTENTION_RETRIES = 200
    }
}
