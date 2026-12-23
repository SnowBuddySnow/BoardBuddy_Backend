package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionSystemException
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

@Service
class ReservationBookingService(
    private val accountRepository: AccountRepository,
    private val crewRepository: CoreCrewRepository,
    private val crewMembershipRepository: CrewMembershipRepository,
    private val crewPermissionService: CrewPermissionService,
    private val reservationBookingRepository: ReservationBookingRepository,
    private val reservationDayRepository: ReservationDayRepository,
    private val reservationGuestRepository: ReservationGuestRepository,
    private val stayChargeRepository: StayChargeRepository,
    private val history: MemoHistory,
    private val managerActionLogRepository: ManagerActionLogRepository,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
    private val profiles: AccountProfileRepository,
    private val passes: SeasonPassService,
    private val stayNotifications: StayNotificationService,
    private val seasonHouseService: SeasonHouseService,
    private val cancellations: ReservationCancellationService,
    private val phoneIdentities: VerifiedPhoneIdentityRepository,
    private val admission: ApplicationAdmissionService? = null,
    private val guestAccess: SeasonGuestAccessService? = null,
    private val flags: FeatureFlags,
    private val reviewNotifications: LateApplicationNotifications? = null,
    private val bookingAvailability: SeasonBookingAvailability? = null,
    private val usageCharges: StayUsageCharges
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

    fun reserveSelfGuest(bookingToken: String, date: LocalDate, stayPolicyVersion: Int?): ReservationBookingResult {
        require(stayPolicyVersion == SeasonPassService.STAY_POLICY_VERSION) { "숙박일 안내에 동의한 후 예약해 주세요." }
        val scope = checkNotNull(guestAccess).scope(bookingToken)
        return reserveWithRetry(scope.sponsorId, scope.crewId, date, scope.guestId, bookingToken)
    }

    fun reserveInHouse(
        accountId: Long,
        seasonHouseId: Long,
        reservationDate: LocalDate,
        guestId: Long?,
        stayPolicyVersion: Int?
    ): ReservationBookingResult {
        require(stayPolicyVersion == SeasonPassService.STAY_POLICY_VERSION) { "숙박일 안내에 동의한 후 예약해 주세요." }
        val ctx = seasonHouseService.requireHouseMember(accountId, seasonHouseId)
        val crewId = ctx.actingLink.crew.id!!
        if (guestId != null && flags.isEnabled(ReleaseFlags.SEASON_GUEST_SELF_BOOKING) && !canManageCrewReservations(ctx.account, ctx.actingLink.crew)) {
            throw ForbiddenException("게스트는 초대 링크에서 직접 예약해 주세요.")
        }
        return reserveWithRetry(accountId, crewId, reservationDate, guestId)
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun admissionStatus(accountId: Long, crewId: Long, date: LocalDate, guestId: Long?, action: ApplicationAdmissionService.Action): ApplicationAdmissionService.View {
        val account = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(account, crew)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        var opensAt: Long? = null
        if (action != ApplicationAdmissionService.Action.LEAVE) {
            validateSeasonHouseActive(link.seasonHouse)
            check(guestId == null || link.guestEnabled) { "Guest reservations are disabled" }
            if (guestId != null) require(reservationGuestRepository.existsById(guestId)) { "Guest not found" }
            // A date that opens soon lets members wait; they are shuffled at the opening instant.
            val (_, opening, reason) = ReservationSchedule.availability(link.seasonHouse, date, nowKst())
            if (reason == "NOT_OPEN_YET" && opening != null) opensAt = opening.atZone(KST).toInstant().toEpochMilli()
            else validateReservationWindow(link.seasonHouse, date)
        }
        // One room per house: an admitted member can book every date they selected.
        return checkNotNull(admission).update(ApplicationAdmissionService.houseScope(link.seasonHouse.id!!),
            ApplicationAdmissionService.reservationPrincipal(accountId), action, opensAt)
    }

    /** Checked once per request before any date is written; see [ApplicationAdmissionService.requireTicket]. */
    fun requireAdmission(accountId: Long, crewId: Long, admissionTicket: String?) {
        val admission = admission ?: return
        val house = seasonHouseService.requireActiveLinkForCrew(crewId).seasonHouse
        admission.requireTicket(ApplicationAdmissionService.houseScope(house.id!!),
            ApplicationAdmissionService.reservationPrincipal(accountId), admissionTicket)
    }

    fun cancelReservation(accountId: Long, crewId: Long, reservationId: Long): ReservationBookingResult {
        var lastFailure: RuntimeException? = null
        for (attempt in 1..MAX_CONTENTION_RETRIES) {
            try {
                return bookingTransactions.execute { cancelOnce(accountId, crewId, reservationId, attempt, allowManagerOverride = false) }!!
            } catch (ex: ObjectOptimisticLockingFailureException) {
                lastFailure = ex
            } catch (ex: DataIntegrityViolationException) {
                lastFailure = ex
            } catch (ex: TransactionSystemException) {
                lastFailure = ex
            } catch (ex: PessimisticLockingFailureException) {
                lastFailure = ex
            }
            if (attempt < MAX_CONTENTION_RETRIES) pauseBeforeRetry(attempt)
        }
        throw IllegalStateException("Reservation cancellation contention remained after retries", lastFailure)
    }

    fun managerCancelReservation(managerId: Long, crewId: Long, reservationId: Long, reason: String? = null): ReservationBookingResult {
        return bookingTransactions.execute {
            val manager = findAccount(managerId)
            val crew = findCrew(crewId)
            val houseLink = seasonHouseService.requireActiveLinkForCrew(crewId)
            val house = houseLink.seasonHouse
            if (!canManageCrewReservations(manager, crew)) {
                throw ForbiddenException("소속 크루 운영진만 예약을 취소할 수 있습니다.")
            }
            val result = cancelOnce(managerId, crewId, reservationId, 1, allowManagerOverride = true)
            managerActionLogRepository.save(
                ManagerActionLog(
                    managerAccount = manager,
                    targetAccount = null,
                    seasonHouseId = house.id,
                    actionType = "RESERVATION_MANAGER_CANCELED",
                    reason = "house=${house.id} crew=$crewId reservation=$reservationId reason=${reason?.trim()?.ifBlank { null } ?: "manager_override"}"
                )
            )
            result
        }!!
    }

    fun approveWaitingBooking(
        managerId: Long,
        crewId: Long,
        reservationId: Long,
        allowCapacityOverride: Boolean = false
    ): WaitlistApprovalResult {
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        return approveWaitingBookingByHouse(managerId, link.seasonHouse.id!!, reservationId, allowCapacityOverride)
    }

    fun approveWaitingBookingByHouse(
        managerId: Long,
        seasonHouseId: Long,
        reservationId: Long,
        allowCapacityOverride: Boolean = false
    ): WaitlistApprovalResult {
        return bookingTransactions.execute {
            val ctx = seasonHouseService.requireHouseManager(managerId, seasonHouseId)
            val reservationDay = cancellations.lockDayForBooking(reservationId)
            require(reservationDay.seasonHouse.id == seasonHouseId) {
                "해당 시즌방의 예약이 아닙니다."
            }
            val targetBooking = reservationDay.findBooking(reservationId)
                .orElseThrow { IllegalArgumentException("Reservation not found: $reservationId") }
            requireNotPast(reservationDay.reservationDate)
            if (targetBooking.participantAccount != null) {
                val targetCrewId = targetBooking.bookingCrew.id!!
                val participantId = targetBooking.participantAccount!!.id!!
                if (!passes.canConfirm(targetCrewId, participantId, reservationDay.reservationDate)) {
                    throw IllegalStateException("대상 부원의 이용권 잔여 박수 또는 이용 기간이 부족하여 승인할 수 없습니다.")
                }
            }

            val guaranteedByCrew = ctx.links.mapNotNull { l -> l.crew.id?.let { it to l.guaranteedCapacity } }.toMap()
            val now = LocalDateTime.now(clock)
            val outcome = reservationDay.approveWaitingBooking(
                reservationId = reservationId,
                approver = ctx.account,
                now = now,
                guaranteedByCrew = guaranteedByCrew,
                allowCapacityOverride = allowCapacityOverride
            )
            reservationDayRepository.saveAndFlush(reservationDay)
            usageCharges.onPromoted(outcome.booking)
            stayNotifications.enqueue(outcome.booking, promoted = true)

            val actionType = if (outcome.exceededHouseCapacity || outcome.exceededGuestCapacity) {
                "WAITLIST_CAPACITY_OVERRIDDEN"
            } else {
                "WAITLIST_MANUALLY_APPROVED"
            }
            managerActionLogRepository.save(
                ManagerActionLog(
                    managerAccount = ctx.account,
                    targetAccount = outcome.booking.participantAccount ?: outcome.booking.requestedByAccount,
                    seasonHouseId = seasonHouseId,
                    actionType = actionType,
                    reason = "house=$seasonHouseId reservation=$reservationId bookingCrew=${outcome.booking.bookingCrew.id} exceededCap=${outcome.exceededHouseCapacity} exceededGuestCap=${outcome.exceededGuestCapacity} encroachedQuota=${outcome.encroachedOtherCrewQuota}"
                )
            )
            if (outcome.exceededHouseCapacity || outcome.exceededGuestCapacity || outcome.encroachedOtherCrewQuota) {
                val actingCrewName = ctx.actingLink?.crew?.name ?: "운영진"
                val detail = if (outcome.exceededGuestCapacity) {
                    "게스트 정원(${ctx.house.guestDailyCapacity}명) 초과로 ${reservationDay.confirmedGuestCount()}명 확정"
                } else if (outcome.exceededHouseCapacity) {
                    "총 정원(${ctx.house.dailyCapacity}명) 초과로 ${reservationDay.confirmedCount()}명 확정"
                } else {
                    "미사용 보장석 활용으로 확정"
                }
                seasonHouseService.notifyPartnerCrewManagers(
                    house = ctx.house,
                    links = ctx.links,
                    actingCrewId = ctx.actingLink?.crew?.id,
                    actingAccount = ctx.account,
                    type = "SEASON_HOUSE_WAITLIST_OVERRIDDEN",
                    title = "공동 시즌방 대기자가 직접 승인되었어요",
                    body = "$actingCrewName 운영진이 ${reservationDay.reservationDate} '${outcome.booking.bookingCrew.name}' 대기자를 직접 승인했습니다 ($detail)."
                )
            }

            WaitlistApprovalResult(
                booking = ReservationBookingResult(
                    outcome.booking.id,
                    outcome.booking.publicCode,
                    outcome.booking.status,
                    outcome.booking.waitlistPosition,
                    1
                ),
                exceededHouseCapacity = outcome.exceededHouseCapacity,
                encroachedOtherCrewQuota = outcome.encroachedOtherCrewQuota
            )
        }!!
    }

    /**
     * Approves or rejects a pending booking of the manager's own crew: guest bookings that need
     * approval and post-deadline applications under review. A late application never held a seat,
     * so approving it into a full house needs [allowCapacityOverride].
     */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun reviewReservation(
        managerId: Long,
        crewId: Long,
        reservationId: Long,
        approve: Boolean,
        allowCapacityOverride: Boolean = false
    ): ReservationBookingResult {
        val manager = findAccount(managerId)
        val crew = findCrew(crewId)
        val houseLink = seasonHouseService.requireActiveLinkForCrew(crewId)
        val house = houseLink.seasonHouse
        if (!canManageCrewReservations(manager, crew)) {
            throw ForbiddenException("소속 크루 운영진만 예약을 심사할 수 있습니다.")
        }
        // Lock the member before the day, in the same order as booking, so pass quota is serialized.
        val keys = reservationBookingRepository.findReviewKeys(reservationId)
            ?: throw IllegalArgumentException("Reservation not found: $reservationId")
        val participantId = keys.participantId
        val bookingCrewId = keys.crewId
        if (approve && participantId != null) crewMembershipRepository.lockActiveMember(bookingCrewId, participantId)
        val reservationDay = cancellations.lockDayForBooking(reservationId)
        require(reservationDay.seasonHouse.id == house.id) { "Reservation does not belong to season house: ${house.id}" }
        val targetBooking = reservationDay.findBooking(reservationId).orElseThrow()
        if (!manager.isPlatformAdmin && targetBooking.bookingCrew.id != crewId) {
            throw ForbiddenException("다른 크루의 예약은 심사할 수 없습니다.")
        }
        require(targetBooking.isPendingApproval()) { "승인 대기 상태의 예약만 심사할 수 있습니다." }
        if (approve) requireNotPast(reservationDay.reservationDate)
        val now = nowKst()
        var overridden = false
        val updated = if (!approve) {
            reservationDay.rejectPendingBooking(reservationId, manager, now)
        } else {
            if (participantId != null && !passes.canConfirm(bookingCrewId, participantId, reservationDay.reservationDate)) {
                throw IllegalStateException("대상 부원의 이용권 잔여 박수 또는 이용 기간이 부족하여 승인할 수 없습니다.")
            }
            if (targetBooking.lateApplication) {
                val outcome = reservationDay.approveLatePendingBooking(reservationId, manager, now, allowCapacityOverride)
                overridden = outcome.exceededHouseCapacity || outcome.exceededGuestCapacity
                outcome.booking
            } else {
                reservationDay.approvePendingBooking(reservationId, manager, now, seasonHouseService.guaranteedCapacityMap(house.id!!))
            }
        }
        reservationDayRepository.saveAndFlush(reservationDay)
        if (updated.isConfirmed()) {
            // Charge with the booking crew's own fees and the pass valid now, not the one at application time.
            if (participantId != null && updated.lateApplication) {
                updated.memberSeasonPass = passes.findActivePassForDate(bookingCrewId, participantId, reservationDay.reservationDate)
                reservationDayRepository.saveAndFlush(reservationDay)
            }
            val bookingLink = if (bookingCrewId == crewId) houseLink else seasonHouseService.requireActiveLinkForCrew(bookingCrewId)
            usageCharges.settleOnConfirmation(updated, bookingLink)
            stayNotifications.enqueue(updated)
        } else if (!approve) {
            // A rejected booking owes nothing; keep settled payments for the refund flow.
            stayChargeRepository.findByReservationId(reservationId)
                .filter { it.paymentStatus == StayChargeStatus.UNPAID }
                .ifPresent { stayChargeRepository.delete(it) }
        }
        val subject = if (updated.guest != null) "GUEST_RESERVATION" else "RESERVATION"
        managerActionLogRepository.save(
            ManagerActionLog(
                managerAccount = manager,
                targetAccount = updated.participantAccount ?: updated.requestedByAccount,
                seasonHouseId = house.id,
                actionType = if (!approve) "${subject}_REJECTED" else if (overridden) "${subject}_CAPACITY_OVERRIDDEN" else "${subject}_APPROVED",
                reason = "house=${house.id} crew=$crewId reservation=$reservationId guest=${updated.guest?.id} late=${updated.lateApplication}"
            )
        )
        if (updated.lateApplication) reviewNotifications?.reviewed(updated, approve)
        return ReservationBookingResult(
            updated.id,
            updated.publicCode,
            updated.status,
            updated.waitlistPosition,
            1
        )
    }

    fun reconcileWaitingDay(dayId: Long) {
        bookingTransactions.execute {
            val day = reservationDayRepository.lockById(dayId).orElse(null) ?: return@execute
            if (!day.seasonHouse.active || day.reservationDate < LocalDate.now(clock)) return@execute
            val guaranteedByCrew = seasonHouseService.guaranteedCapacityMap(day.seasonHouse.id!!)
            val promoted = day.promoteAvailable(guaranteedByCrew) { candidate ->
                candidate.participantAccount?.let {
                    passes.canConfirm(candidate.bookingCrew.id!!, it.id!!, day.reservationDate)
                } ?: true
            }
            if (promoted.isNotEmpty()) {
                reservationDayRepository.saveAndFlush(day)
                promoted.forEach { usageCharges.onPromoted(it); stayNotifications.enqueue(it, true) }
            }
        }
    }

    @Transactional(readOnly = true)
    fun getReservationDay(accountId: Long, crewId: Long, reservationDate: LocalDate): ReservationDayView {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        return buildDayView(requester, crew, link.seasonHouse, reservationDate)
    }

    @Transactional(readOnly = true)
    fun getReservationDayByHouse(accountId: Long, seasonHouseId: Long, reservationDate: LocalDate): ReservationDayView {
        val ctx = seasonHouseService.requireHouseMember(accountId, seasonHouseId)
        return buildDayView(ctx.account, ctx.actingLink.crew, ctx.house, reservationDate)
    }

    private fun buildDayView(
        requester: Account,
        viewerCrew: CoreCrew,
        house: SeasonHouse,
        reservationDate: LocalDate
    ): ReservationDayView {
        val viewerCrewId = viewerCrew.id!!
        val links = seasonHouseService.activeLinksForHouse(house.id!!)
        val canManage = canManageHouse(requester, viewerCrew, house)
        val reservationDay = reservationDayRepository.findBySeasonHouseAndReservationDate(house, reservationDate).orElse(null)
        val now = nowKst()
        val availability = dayAvailability(house, reservationDate, now, reservationDay)
        val settlements = if (canManage && reservationDay != null) {
            loadReservationSettlements(reservationDay.bookings.filter { it.bookingCrew.id == viewerCrewId })
        } else {
            emptyMap()
        }
        val chargePayments = if (canManage && reservationDay != null) {
            settlements.mapNotNull { (id, charge) -> charge.paymentStatus.toLegacyPaymentStatus()?.let { id to it } }.toMap()
        } else {
            emptyMap()
        }

        val view = (reservationDay?.let {
            ReservationDayView.from(it, viewerCrewId, links, canManage, chargePayments, settlements, now.toLocalDate())
        } ?: ReservationDayView(
            reservationDayId = null,
            crewId = viewerCrewId,
            seasonHouseId = house.id,
            seasonHouseName = house.name,
            shared = links.size > 1,
            reservationDate = reservationDate,
            capacityLimited = house.capacityLimited,
            capacity = house.dailyCapacity,
            confirmedCount = 0,
            waitingCount = 0,
            canManageReservations = canManage,
            crewSummaries = links.map { l ->
                ReservationDayView.CrewDaySummary(
                    crewId = l.crew.id!!,
                    crewName = l.crew.name,
                    shortName = l.effectiveDisplayLabel(),
                    badgeColor = l.badgeColor.name,
                    guaranteedCapacity = l.guaranteedCapacity,
                    confirmedCount = 0,
                    waitingCount = 0
                )
            },
            reservations = emptyList()
        )).copy(bookable = availability.bookable, cancellable = ReservationSchedule.cancellationAllowed(house, reservationDate, now), opensAt = availability.opensAt, unavailableReason = availability.unavailableReason, bookingMode = availability.bookingMode)

        val ids = view.reservations.mapNotNull { it.participantAccountId }.distinct()
        val rolesByCrewAndAccount = if (ids.isEmpty()) emptyMap() else {
            val crewIds = links.mapNotNull { it.crew.id }.toSet()
            crewIds.flatMap { cid ->
                crewMembershipRepository.findAllByCrewIdAndAccountIdInAndStatus(cid, ids, CrewMembershipStatus.ACTIVE)
            }.associate { (it.crew.id to it.account.id) to it.role.name }
        }
        val participantProfiles = if (ids.isEmpty()) emptyMap() else profiles.findByAccountIdIn(ids).associateBy { it.accountId }
        val activeMembers = rolesByCrewAndAccount.keys.filter { it.first == viewerCrewId }.mapNotNull { it.second }.toSet()
        val phones = sharedPhones(view.reservations, viewerCrewId, canManage, participantProfiles, activeMembers, reservationDate < now.toLocalDate())
        return view.copy(
            reservations = view.reservations.map { item ->
                item.copy(
                    memberRole = rolesByCrewAndAccount[item.crewId to item.participantAccountId],
                    participantName = item.participantName ?: participantProfiles[item.participantAccountId]?.displayName,
                    participantGender = participantProfiles[item.participantAccountId]?.gender,
                    participantPhoneNumber = item.reservationId?.let { phones[it] }
                )
            }
        )
    }

    /**
     * Booking state of every night in a range, from the same rule as the single-night response. It reads
     * no reservation rows and creates none, so a calendar can show a whole month in one cheap call.
     */
    @Transactional(readOnly = true)
    fun listDayAvailability(accountId: Long, crewId: Long, from: LocalDate, to: LocalDate): List<ReservationDayAvailability> {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)
        val house = seasonHouseService.requireActiveLinkForCrew(crewId).seasonHouse
        require(!from.isAfter(to)) { "from must be on or before to" }
        require(java.time.temporal.ChronoUnit.DAYS.between(from, to) < MAX_AVAILABILITY_RANGE_DAYS) {
            "The range must not exceed $MAX_AVAILABILITY_RANGE_DAYS days"
        }
        val now = nowKst()
        val rules = bookingAvailability
        if (rules != null) {
            return rules.range(house, from, to, now).map {
                ReservationDayAvailability(it.date, it.bookable, it.opensAt, it.unavailableReason, it.bookingMode)
            }
        }
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { date ->
            val (bookable, opensAt, reason) = ReservationSchedule.availability(house, date, now)
            ReservationDayAvailability(date, bookable, opensAt, reason, if (bookable) "REGULAR" else null)
        }.toList()
    }

    private fun dayAvailability(house: SeasonHouse, date: LocalDate, now: LocalDateTime, day: ReservationDay?): SeasonBookingAvailability.Day {
        val rules = bookingAvailability
        if (rules != null) return rules.day(house, date, now, day?.confirmedCount() ?: 0L, day?.confirmedGuestCount() ?: 0L)
        val (bookable, opensAt, reason) = ReservationSchedule.availability(house, date, now)
        return SeasonBookingAvailability.Day(date, bookable, opensAt, reason, if (bookable) "REGULAR" else null)
    }

    @Transactional(readOnly = true)
    fun listReservationDays(accountId: Long, crewId: Long, from: LocalDate, to: LocalDate): List<ReservationDayView> {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        validateBookableMember(requester, crew)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        val house = link.seasonHouse
        if (from.isAfter(to)) {
            throw IllegalArgumentException("from must be on or before to")
        }
        val links = seasonHouseService.activeLinksForHouse(house.id!!)
        val canManage = canManageHouse(requester, crew, house)
        val days = reservationDayRepository.findBySeasonHouseAndReservationDateBetweenOrderByReservationDateAsc(house, from, to)
        val settlements = if (canManage) {
            loadReservationSettlements(days.flatMap { it.bookings }.filter { it.bookingCrew.id == crewId })
        } else {
            emptyMap()
        }
        val chargePayments = if (canManage) {
            settlements.mapNotNull { (id, charge) -> charge.paymentStatus.toLegacyPaymentStatus()?.let { id to it } }.toMap()
        } else {
            emptyMap()
        }
        val ids = days.flatMap { it.bookings }.mapNotNull { it.participantAccount?.id }.distinct()
        val participantProfiles = if (ids.isEmpty()) emptyMap() else profiles.findByAccountIdIn(ids).associateBy { it.accountId }
        // 항상 동의 ends when the member leaves the crew, so past bookings of former members stay hidden.
        val sharingIds = if (canManage) participantProfiles.values.filter { it.phoneSharingAlways }.mapNotNull { it.accountId } else emptyList()
        val sharingMembers = if (sharingIds.isEmpty()) emptySet() else {
            crewMembershipRepository.findAllByCrewIdAndAccountIdInAndStatus(crewId, sharingIds, CrewMembershipStatus.ACTIVE)
                .mapNotNull { it.account.id }.toSet()
        }
        val now = nowKst()
        return days.map { day ->
            val available = dayAvailability(house, day.reservationDate, now, day)
            val view = ReservationDayView.from(day, crewId, links, canManage, chargePayments, settlements, now.toLocalDate())
            val phones = sharedPhones(view.reservations, crewId, canManage, participantProfiles, sharingMembers, day.reservationDate < now.toLocalDate())
            view.copy(
                bookable = available.bookable, opensAt = available.opensAt, unavailableReason = available.unavailableReason,
                bookingMode = available.bookingMode,
                cancellable = ReservationSchedule.cancellationAllowed(house, day.reservationDate, now),
                reservations = view.reservations.map { item ->
                    item.copy(
                        participantName = item.participantName ?: participantProfiles[item.participantAccountId]?.displayName,
                        participantGender = participantProfiles[item.participantAccountId]?.gender,
                        participantPhoneNumber = item.reservationId?.let { phones[it] }
                    )
                }
            )
        }
    }

    /**
     * Phone numbers the booking crew's managers may see, by reservation: the member agreed for that stay
     * (이번만 동의, until it is over and settled) or for every stay (항상 동의). Partner crews and
     * members never get them. See [StayPhoneSharing].
     */
    private fun sharedPhones(
        items: List<ReservationDayView.ReservationBookingView>,
        viewerCrewId: Long,
        canManage: Boolean,
        participantProfiles: Map<Long?, com.boardbuddy.boardbuddyserver.account.domain.AccountProfile>,
        activeMembers: Set<Long>,
        nightPassed: Boolean
    ): Map<Long, String> {
        if (!canManage) return emptyMap()
        val sharing = items.filter { item ->
            item.reservationId != null && item.participantAccountId != null && item.crewId == viewerCrewId &&
                StayPhoneSharing.visible(
                    phoneShared = item.phoneShared,
                    always = participantProfiles[item.participantAccountId]?.phoneSharingAlways == true,
                    activeMember = item.participantAccountId in activeMembers,
                    status = item.status,
                    nightPassed = nightPassed,
                    stayCompleted = item.stayCompleted,
                    settlementStatus = item.settlementStatus,
                    settlementAmountKrw = item.settlementAmountKrw
                )
        }
        if (sharing.isEmpty()) return emptyMap()
        val numbers = phoneIdentities.findAllByAccountIdIn(sharing.mapNotNull { it.participantAccountId }.distinct())
            .associate { it.account.id to it.normalizedPhoneNumber }
        return sharing.mapNotNull { item -> numbers[item.participantAccountId]?.let { item.reservationId!! to it } }.toMap()
    }

    /** 이번만 동의 at booking time: share the member's phone number with the house managers for this stay. */
    @Transactional
    fun sharePhoneForStay(accountId: Long, reservationId: Long) {
        val booking = reservationBookingRepository.findById(reservationId).orElse(null) ?: return
        if (booking.participantAccount?.id != accountId || booking.phoneShared) return
        booking.phoneShared = true
        booking.phoneSharedAt = LocalDateTime.now(clock)
    }

    @Transactional(readOnly = true)
    fun reservationMemoHistory(accountId: Long, crewId: Long, reservationId: Long): List<RevisionView> {
        if (!canManageCrewReservations(findAccount(accountId), findCrew(crewId)))
            throw com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException("운영진만 조회할 수 있습니다.")
        val booking = reservationBookingRepository.findById(reservationId).orElse(null)
        if (booking == null || booking.bookingCrew.id != crewId)
            throw com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException("Reservation not found")
        return if (booking.managerMemo == null) emptyList() else history.list(reservation = reservationId)
    }

    @Transactional
    fun updateReservationManagementDetails(
        accountId: Long,
        crewId: Long,
        reservationId: Long,
        paymentStatus: PaymentStatus?,
        managerMemo: String?,
        expectedManagerMemo: String? = null
    ): Pair<ReservationBooking, PaymentStatus?> {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        if (!canManageCrewReservations(requester, crew)) {
            throw IllegalStateException("Reservation management requires a crew manager role")
        }
        val booking = reservationBookingRepository.lockForCompletion(reservationId)
            .orElseThrow { IllegalArgumentException("Reservation not found: $reservationId") }
        if (booking.bookingCrew.id != crewId) {
            throw IllegalArgumentException("Reservation does not belong to this crew")
        }
        val before = booking.managerMemo
        // Older clients omit this field. The editor sends an empty string for an initially empty memo.
        if (expectedManagerMemo != null && before.orEmpty() != expectedManagerMemo)
            throw org.springframework.dao.OptimisticLockingFailureException("Memo changed")
        booking.updateManagerMemo(managerMemo)
        val after = booking.managerMemo
        if (before != after) {
            if (after == null) history.removeReservation(reservationId)
            else history.record(accountId, before, after, reservation = reservationId)
            managerActionLogRepository.save(ManagerActionLog(managerAccount = requester, targetAccount = booking.participantAccount,
                actionType = if (after == null) "RESERVATION_MEMO_CLEARED" else "RESERVATION_MEMO_UPDATED",
                reason = "crew=$crewId reservation=$reservationId"))
        }
        val savedBooking = reservationBookingRepository.save(booking)

        val existingCharge = stayChargeRepository.findByReservationId(reservationId).orElse(null)
        if (paymentStatus != null && !savedBooking.isConfirmed() &&
            (existingCharge == null || paymentStatus == PaymentStatus.UNPAID || existingCharge.paymentStatus == StayChargeStatus.UNPAID)) {
            throw IllegalArgumentException(UNCONFIRMED_CHARGE_MESSAGE)
        }
        if (paymentStatus != null && existingCharge?.paymentStatus in setOf(StayChargeStatus.WAIVED, StayChargeStatus.REFUNDED)) {
            throw jakarta.persistence.OptimisticLockException("면제·환불은 전체 정산 상태를 확인한 뒤 변경해 주세요.")
        }
        if (paymentStatus != null && existingCharge?.isBillable() != true && defaultUsageFeeForBooking(savedBooking) == 0) {
            // Stays on a prepaid pass have nothing to collect, so there is no payment to confirm.
            throw IllegalArgumentException("이용금이 없는 숙박이라 입금 상태를 바꿀 수 없어요.")
        }
        val resolvedPaymentStatus: PaymentStatus? = if (paymentStatus != null) {
            val targetStatus = if (paymentStatus == PaymentStatus.PAID) StayChargeStatus.PAID else StayChargeStatus.UNPAID
            val now = nowKst()
            val charge = existingCharge ?: StayCharge(
                chargeKind = StayChargeKind.STAY_USAGE_FEE,
                reservation = savedBooking,
                amountKrw = defaultUsageFeeForBooking(savedBooking),
                paymentStatus = targetStatus
            )
            charge.updateSettlement(
                amountKrw = null,
                paymentStatus = targetStatus,
                depositorName = charge.depositorName,
                note = charge.note,
                verifier = requester,
                now = now
            )
            stayChargeRepository.save(charge)
            paymentStatus
        } else {
            existingCharge?.paymentStatus?.toLegacyPaymentStatus()
        }
        return savedBooking to resolvedPaymentStatus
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
        if (booking.bookingCrew.id != crewId) {
            throw IllegalArgumentException("Reservation does not belong to this crew")
        }
        if (booking.participantAccount == null || booking.participantAccount!!.id != accountId) {
            throw IllegalStateException("Only the reservation participant can change teaching")
        }
        validateBookableMember(findAccount(accountId), booking.bookingCrew)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        if (requested) validateSeasonHouseActive(link.seasonHouse)
        if (requested && (!link.teachingEnabled || booking.status != ReservationStatus.CONFIRMED)) {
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
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        val house = link.seasonHouse
        if (from.isAfter(to)) {
            throw IllegalArgumentException("from must be on or before to")
        }
        var cursor = from
        while (!cursor.isAfter(to)) {
            findOrCreateReservationDay(house, cursor)
            cursor = cursor.plusDays(1)
        }
        return listReservationDays(accountId, crewId, from, to)
    }

    private fun reserveWithRetry(accountId: Long, crewId: Long, reservationDate: LocalDate, guestId: Long?, bookingToken: String? = null): ReservationBookingResult {
        var lastFailure: RuntimeException? = null
        for (attempt in 1..MAX_CONTENTION_RETRIES) {
            try {
                val outcome = bookingTransactions.execute { reserveOnce(accountId, crewId, reservationDate, guestId, attempt, bookingToken) }!!
                // Refusals that follow waiter promotions are thrown only after those promotions commit.
                outcome.refusal?.let { throw it }
                return outcome.result!!
            } catch (ex: ObjectOptimisticLockingFailureException) {
                lastFailure = ex
            } catch (ex: DataIntegrityViolationException) {
                lastFailure = ex
            } catch (ex: TransactionSystemException) {
                lastFailure = ex
            } catch (ex: PessimisticLockingFailureException) {
                lastFailure = ex
            }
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
        attempt: Int,
        bookingToken: String? = null
    ): ReserveOutcome {
        val invitation = bookingToken?.let { checkNotNull(guestAccess).session(it, lock = true) }
        if (invitation != null && (invitation.createdBy.id != accountId || invitation.crew?.id != crewId || invitation.verifiedGuest?.id != guestId)) {
            throw ForbiddenException("게스트 예약 인증 정보를 확인해 주세요.")
        }
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        val link = seasonHouseService.lockActiveLinkForCrew(crewId)
        val house = link.seasonHouse

        validateBookableMember(requester, crew)
        validateSeasonHouseActive(house)
        if (guestId != null && !link.guestEnabled) {
            throw IllegalStateException("시즌방 게스트 예약이 비활성화된 크루입니다.")
        }
        val late = validateReservationWindow(house, reservationDate) == ReservationSchedule.BookingPhase.LATE
        crewMembershipRepository.lockActiveMember(crewId, accountId).orElseThrow { IllegalStateException("활성 크루 소속이 필요합니다.") }
        val reservationDay = findOrCreateReservationDay(house, reservationDate)
        val guest = if (guestId == null) null else reservationGuestRepository.findById(guestId)
            .orElseThrow { IllegalArgumentException("Guest not found: $guestId") }

        // The day row is the serialization point for creation and promotion. Replays must
        // observe the committed active row before quota checks or any write side effects.
        val existing = reservationDay.bookings.firstOrNull { candidate ->
            candidate.isActive() && if (guest == null) candidate.participantAccount?.id == accountId
            else candidate.guest?.id == guest.id
        }
        if (existing != null) {
            check(existing.bookingCrew.id == crewId &&
                (guest == null || existing.requestedByAccount.id == accountId)) {
                if (guest == null) "Participant already has a reservation for this day"
                else "Guest already has a reservation for this day"
            }
            return ReserveOutcome(ReservationBookingResult(existing.id, existing.publicCode, existing.status, existing.waitlistPosition, attempt))
        }

        val activePass = if (guest == null) passes.findActivePassForDate(crewId, accountId, reservationDate) else null
        val guaranteedByCrew = seasonHouseService.guaranteedCapacityMap(house.id!!)

        // After the deadline, crew guarantees no longer reserve seats; waiters still go first.
        val seatGuarantees = if (late) emptyMap() else guaranteedByCrew
        val earlierPromotions = reservationDay.promoteAvailable(seatGuarantees) { candidate ->
            candidate.participantAccount?.let {
                passes.canConfirm(candidate.bookingCrew.id!!, it.id!!, reservationDate)
            } ?: true
        }
        val refusal = when {
            late && !reservationDay.hasLateApplicationSeat(isGuest = guest != null) ->
                SeasonHouseConflictException("남은 자리가 없어 추가 신청을 받을 수 없어요.", code = "LATE_CAPACITY_FULL")
            guest == null && (late || reservationDay.canAutoConfirmForCrew(crewId, guaranteedByCrew))
                && !passes.canConfirm(crewId, accountId, reservationDate) ->
                IllegalStateException("이용권 잔여 박수 또는 이용 기간을 확인해 주세요.")
            else -> null
        }
        if (refusal != null) {
            // Waiters promoted above took the seat fairly; keep them confirmed instead of rolling back.
            if (earlierPromotions.isEmpty()) throw refusal
            reservationDayRepository.saveAndFlush(reservationDay)
            earlierPromotions.forEach { usageCharges.onPromoted(it); stayNotifications.enqueue(it, true) }
            return ReserveOutcome(refusal = refusal)
        }
        val requireGuestApproval = guest != null && link.guestApprovalMode == GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL
        val requireLateApproval = late && house.lateApplicationApprovalMode == LateApplicationApprovalMode.MANAGER_APPROVAL
        val booking = reservationDay.createBooking(
            bookingCrew = crew,
            requester = requester,
            participant = if (guest == null) requester else null,
            guest = guest,
            guaranteedByCrew = seatGuarantees,
            requireManagerApproval = requireGuestApproval || requireLateApproval,
            memberSeasonPass = activePass
        )
        booking.lateApplication = late

        // requestedByAccount remains the sponsoring member; this relation records self-service provenance.
        booking.guestInvitation = invitation
        booking.stayPolicyVersion = SeasonPassService.STAY_POLICY_VERSION
        booking.stayPolicyAcceptedAt = LocalDateTime.now(clock)
        val persistedDay = reservationDayRepository.saveAndFlush(reservationDay)
        // Rejected/canceled history is not the new booking. Cascade merge may replace
        // the new object, so select its active managed copy from the saved aggregate.
        val persistedBooking = persistedDay.bookings.single { candidate ->
            candidate.isActive() && if (guest == null) candidate.participantAccount?.id == accountId
            else candidate.guest?.id == guest.id
        }

        // Only a confirmed stay owes a fee; waiting and pending bookings are charged on confirmation.
        ensureUsageCharge(persistedBooking, link)

        earlierPromotions.forEach { usageCharges.onPromoted(it); stayNotifications.enqueue(it, true) }
        if (persistedBooking.isConfirmed()) stayNotifications.enqueue(persistedBooking)
        if (persistedBooking.lateApplication && persistedBooking.isPendingApproval()) reviewNotifications?.requested(persistedBooking)
        return ReserveOutcome(ReservationBookingResult(
            persistedBooking.id,
            persistedBooking.publicCode,
            persistedBooking.status,
            persistedBooking.waitlistPosition,
            attempt
        ))
    }

    /** Either a booking result or a refusal to throw once the transaction has committed. */
    private class ReserveOutcome(val result: ReservationBookingResult? = null, val refusal: RuntimeException? = null)

    private fun cancelOnce(
        accountId: Long,
        crewId: Long,
        reservationId: Long,
        attempt: Int,
        allowManagerOverride: Boolean
    ): ReservationBookingResult {
        val requester = findAccount(accountId)
        val crew = findCrew(crewId)
        val link = seasonHouseService.lockActiveLinkForCrew(crewId)
        val house = link.seasonHouse
        if (!allowManagerOverride) {
            validateBookableMember(requester, crew)
        }

        val reservationDay = cancellations.lockDayForBooking(reservationId)
        if (reservationDay.seasonHouse.id != house.id) {
            throw IllegalArgumentException("Reservation does not belong to season house for crew: $crewId")
        }

        val targetBooking = reservationDay.findBooking(reservationId).orElseThrow()
        if (!requester.isPlatformAdmin && targetBooking.bookingCrew.id != crew.id) {
            throw ForbiddenException("다른 크루의 예약은 취소할 수 없습니다.")
        }
        // A booking that never got a seat (waiting or under review) can always be withdrawn.
        val withdrawingReview = !targetBooking.isConfirmed()
        if (!allowManagerOverride && !withdrawingReview) {
            val nowKst = ZonedDateTime.now(clock).withZoneSameInstant(KST).toLocalDateTime()
            val cutoffKst = house.cancelCutoffDateTimeKst(reservationDay.reservationDate)
            require(ReservationSchedule.cancellationAllowed(house, reservationDay.reservationDate, nowKst)) {
                if (house.cancelCutoffMode == CancelCutoffMode.BOOKING_PERIOD)
                    "신청·취소 가능 기간이 아닙니다. 운영진에게 문의해 주세요."
                else "취소 마감 시간(${cutoffKst.toLocalTime()} KST)이 지난 숙박 예약은 운영진에게 문의해 주세요."
            }
        }

        val guaranteedByCrew = seasonHouseService.guaranteedCapacityMap(house.id!!)
        val canceled = cancellations.cancelLocked(
            reservationDay, listOf(reservationId), requester, allowManagerOverride, guaranteedByCrew
        ).single()
        return ReservationBookingResult(
            canceled.id,
            canceled.publicCode,
            canceled.status,
            canceled.waitlistPosition,
            attempt
        )
    }

    private fun ensureUsageCharge(booking: ReservationBooking, link: SeasonHouseCrew) =
        usageCharges.ensureForConfirmed(booking, link)

    private fun defaultUsageFeeForBooking(booking: ReservationBooking, link: SeasonHouseCrew? = null): Int {
        return if (booking.guest != null) {
            val crewLink = link ?: booking.bookingCrew.id?.let { seasonHouseService.findActiveLinkForCrew(it) }
            crewLink?.guestPerNightFeeKrw ?: 0
        } else {
            if (booking.memberSeasonPass?.passType == com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.PAYG) {
                booking.id?.let { id -> stayChargeRepository.findByReservationId(id).orElse(null)?.let { return it.amountKrw } }
                (link ?: seasonHouseService.findActiveLinkForCrew(booking.bookingCrew.id!!))?.paygPerNightFeeKrw ?: 0
            } else booking.memberSeasonPass?.perNightFeeKrw ?: 0
        }
    }

    private fun loadReservationSettlements(bookings: Collection<ReservationBooking>): Map<Long, StayCharge> {
        val ids = bookings.mapNotNull { it.id }
        // A stay with nothing to collect has no settlement to show or count.
        return if (ids.isEmpty()) emptyMap() else stayChargeRepository.findAllByReservationIdIn(ids)
            .filter { it.isBillable() && (it.reservation!!.isConfirmed() || it.paymentStatus != StayChargeStatus.UNPAID) }
            .associateBy { it.reservation!!.id!! }
    }

    private fun StayChargeStatus.toLegacyPaymentStatus(): PaymentStatus? = when (this) {
        StayChargeStatus.PAID -> PaymentStatus.PAID
        StayChargeStatus.UNPAID -> PaymentStatus.UNPAID
        StayChargeStatus.WAIVED, StayChargeStatus.REFUNDED -> null
    }

    private fun findOrCreateReservationDay(house: SeasonHouse, reservationDate: LocalDate): ReservationDay {
        return reservationDayRepository.lockByHouseAndDate(house, reservationDate)
            .orElseGet {
                reservationDayRepository.saveAndFlush(
                    ReservationDay(
                        seasonHouse = house,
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

    private fun validateSeasonHouseActive(house: SeasonHouse) {
        if (!house.active) {
            throw IllegalStateException("Season house is not active")
        }
    }

    private fun canManageCrewReservations(account: Account, crew: CoreCrew): Boolean {
        if (account.isPlatformAdmin) return true
        return crewPermissionService.canManageReservations(account, crew)
    }

    private fun canManageHouse(account: Account, crew: CoreCrew, house: SeasonHouse): Boolean {
        if (account.isPlatformAdmin) return true
        if (crewPermissionService.canManageReservations(account, crew)) return true
        return house.id?.let { seasonHouseService.canManageHouse(account, it) } ?: false
    }

    private fun lateApplicationActive(house: SeasonHouse): Boolean =
        bookingAvailability?.lateApplicationActive(house)
            ?: (house.lateApplicationEnabled && flags.isEnabled(ReleaseFlags.SEASON_LATE_APPLICATION))

    /** Schedule checks only; a late application's remaining seat is checked under the day lock. */
    private fun validateReservationWindow(house: SeasonHouse, reservationDate: LocalDate): ReservationSchedule.BookingPhase {
        val now = nowKst()
        if (reservationDate.isBefore(now.toLocalDate())) throw IllegalStateException("Reservation date is in the past")
        val decision = ReservationSchedule.booking(house, reservationDate, now, lateApplicationActive(house))
        if (decision.phase == ReservationSchedule.BookingPhase.LATE) return decision.phase
        check(decision.reason != "SAME_DAY_BOOKING_CLOSED") { "숙박 당일에는 추가 신청을 받지 않아요." }
        if (house.cancelCutoffMode == CancelCutoffMode.BOOKING_PERIOD) {
            check(ReservationSchedule.availability(house, reservationDate, now).first) {
                "신청·취소 가능 기간이 아닙니다. 오픈 일정과 마감 시각을 확인해 주세요."
            }
        }
        val window = currentReservationWindow(house, now)
        if (reservationDate.isBefore(window.earliestReservationDate)) {
            throw IllegalStateException("Reservation date is before the current reservation window")
        }
        if (reservationDate.isAfter(window.latestReservationDate)) {
            throw IllegalStateException("Reservation date is outside the current reservation window")
        }
        return ReservationSchedule.BookingPhase.REGULAR
    }

    private fun currentReservationWindow(house: SeasonHouse, now: LocalDateTime): ReservationWindow {
        val range = ReservationSchedule.window(house, now)
        return ReservationWindow(range.startsOn, range.endsOn ?: LocalDate.MAX)
    }

    private fun nowKst(): LocalDateTime = ZonedDateTime.now(clock).withZoneSameInstant(KST).toLocalDateTime()

    /** A night that has already passed in KST can no longer be confirmed; correct it through settlement instead. */
    private fun requireNotPast(date: LocalDate) {
        require(!date.isBefore(nowKst().toLocalDate())) { "지난 날짜의 신청은 승인할 수 없어요." }
    }

    private data class ReservationWindow(
        val earliestReservationDate: LocalDate,
        val latestReservationDate: LocalDate
    )

    data class WaitlistApprovalResult(
        val booking: ReservationBookingResult,
        val exceededHouseCapacity: Boolean,
        val encroachedOtherCrewQuota: Boolean
    )

    companion object {
        private const val MAX_CONTENTION_RETRIES = 200
        /** Two calendar months, so a month view with its leading and trailing weeks fits in one call. */
        private const val MAX_AVAILABILITY_RANGE_DAYS = 62L
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        const val UNCONFIRMED_CHARGE_MESSAGE = "확정된 숙박에만 이용금을 입력할 수 있어요."
    }
}
