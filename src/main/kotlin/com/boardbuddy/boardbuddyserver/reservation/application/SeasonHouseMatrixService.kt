package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMemberManagerNote
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.ManagerNoteCategory
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMemberManagerNoteRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassPlan
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.WaitlistReason
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassPlanRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.stereotype.Service
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import org.springframework.transaction.annotation.Transactional
import java.text.Collator
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale

@Service
class SeasonHouseMatrixService(
    private val access: SeasonPassService,
    private val seasonHouseService: SeasonHouseService,
    private val crewRepository: CoreCrewRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val profileRepository: AccountProfileRepository,
    private val accountRepository: AccountRepository,
    private val dayRepository: ReservationDayRepository,
    private val bookingRepository: ReservationBookingRepository,
    private val passPlanRepository: SeasonPassPlanRepository,
    private val passRepository: SeasonPassRepository,
    private val chargeRepository: StayChargeRepository,
    private val noteRepository: CrewMemberManagerNoteRepository,
    private val eventRepository: EventRepository,
    private val history: MemoHistory,
    private val auditRepository: ManagerActionLogRepository,
    private val clock: Clock
) {
    private val koreanCollator: Collator = Collator.getInstance(Locale.KOREAN)

    @Transactional(readOnly = true)
    fun getMatrix(managerId: Long, crewId: Long, from: LocalDate, to: LocalDate): MatrixView {
        access.requireManager(managerId, crewId)
        require(!from.isAfter(to)) { "시작일은 종료일보다 이후일 수 없습니다." }
        require(!from.plusDays(62).isBefore(to)) { "조회 기간은 최대 62일까지 지원합니다." }

        val crew = crewRepository.findById(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        val actingLink = seasonHouseService.requireActiveLinkForCrew(crewId)
        val house = actingLink.seasonHouse
        val links = seasonHouseService.activeLinksForHouse(house.id!!)
        val linksByCrewId = links.associateBy { it.crew.id }
        val nowKst = ZonedDateTime.now(clock).withZoneSameInstant(ReservationBookingService.KST).toLocalDateTime()

        val daysList = mutableListOf<LocalDate>()
        var cursor = from
        while (!cursor.isAfter(to)) {
            daysList.add(cursor)
            cursor = cursor.plusDays(1)
        }

        val reservationDays = dayRepository.findBySeasonHouseAndReservationDateBetweenOrderByReservationDateAsc(house, from, to)
        val bookingsByDate = reservationDays.associate { it.reservationDate to it.bookings.filter { b -> b.isActive() } }
        val allActiveBookings = bookingsByDate.values.flatten()

        // Active memberships of my crew
        val activeMemberships = membershipRepository.findAllByCrewIdAndStatus(crewId, CrewMembershipStatus.ACTIVE)
        val memberAccountIds = activeMemberships.mapNotNull { it.account.id }
        val partnerParticipantIds = allActiveBookings
            .filter { it.participantAccount != null && it.bookingCrew.id != crewId }
            .mapNotNull { it.participantAccount!!.id }
        val requesterAccountIds = allActiveBookings.mapNotNull { it.requestedByAccount.id }
        val allAccountIds = (memberAccountIds + partnerParticipantIds + requesterAccountIds).toSet()
        val profilesByAccountId = if (allAccountIds.isEmpty()) emptyMap()
        else profileRepository.findByAccountIdIn(allAccountIds).associateBy { it.accountId }

        // Passes + Pass Charges + Reservation Charges (strictly scoped to my crew)
        val membershipIds = activeMemberships.mapNotNull { it.id }
        val passesByMembership = if (membershipIds.isEmpty()) emptyMap()
        else passRepository.findAllByMembershipIdInOrderByStartsOnDesc(membershipIds).groupBy { it.membership.id!! }

        val activePassByMembership = membershipIds.associateWith { mId ->
            val list = passesByMembership[mId].orEmpty()
            val today = nowKst.toLocalDate()
            list.firstOrNull { today >= it.startsOn && today <= it.endsOn }
                ?: list.filter { it.startsOn > today }.minByOrNull { it.startsOn }
                ?: list.firstOrNull()
        }

        val passUsageByKey = if (membershipIds.isEmpty()) emptyMap()
        else bookingRepository.summarizePassUsage(crewId, membershipIds, nowKst.toLocalDate()).associateBy { it.accountId to it.startsOn }

        val activePassIds = activePassByMembership.values.mapNotNull { it?.id }
        val passChargesByPassId = if (activePassIds.isEmpty()) emptyMap()
        else chargeRepository.findAllByMemberSeasonPassIdIn(activePassIds).associateBy { it.memberSeasonPass!!.id!! }

        val myCrewBookingIds = allActiveBookings.filter { it.bookingCrew.id == crewId }.mapNotNull { it.id }
        val stayChargesByReservationId = if (myCrewBookingIds.isEmpty()) emptyMap()
        // A stay with nothing to collect has no settlement to show or count.
        else chargeRepository.findAllByReservationIdIn(myCrewBookingIds).filter { it.isBillable() }.associateBy { it.reservation!!.id!! }

        // Private manager notes — strictly my crew only
        val notesByMembership = if (membershipIds.isEmpty()) emptyMap()
        else noteRepository.findAllByMembershipIdInAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(membershipIds)
            .groupBy { it.membership.id!! }

        // My crew member rows sorted in Korean alphabetical (가나다) order
        val myCrewMemberBookingsByAccount = allActiveBookings
            .filter { it.participantAccount != null && it.bookingCrew.id == crewId }
            .groupBy { it.participantAccount!!.id!! }

        val memberRows = activeMemberships.map { membership ->
            val accountId = membership.account.id!!
            val profile = profilesByAccountId[accountId]
            val name = profile?.displayName ?: "회원 #$accountId"
            val pass = activePassByMembership[membership.id!!]
            val passUsage = pass?.let { passUsageByKey[accountId to it.startsOn] }
            val committed = passUsage?.committed ?: 0L
            val completed = passUsage?.completed ?: 0L
            val passCharge = pass?.id?.let { passChargesByPassId[it] }
            val notes = notesByMembership[membership.id!!].orEmpty()
            val penaltyTotal = notes.sumOf { it.penaltyDelta }

            val cells = myCrewMemberBookingsByAccount[accountId].orEmpty().associate { b ->
                b.reservationDay.reservationDate.toString() to toCellView(b, stayChargesByReservationId[b.id], includePrivateDetails = true, today = nowKst.toLocalDate())
            }

            MemberMatrixRow(
                membershipId = membership.id!!,
                accountId = accountId,
                name = name,
                studentNumber = profile?.studentNumber,
                role = membership.role.name,
                pass = pass?.let {
                    PassCellSummary(
                        passId = it.id!!,
                        planId = it.plan?.id,
                        name = it.name,
                        startsOn = it.startsOn,
                        endsOn = it.endsOn,
                        totalNights = it.totalNights,
                        usedNights = completed,
                        reservedNights = (committed - completed).coerceAtLeast(0),
                        remainingNights = it.totalNights?.let { total -> (total.toLong() - committed).coerceAtLeast(0) },
                        perNightFeeKrw = if (it.passType == com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.PAYG) actingLink.paygPerNightFeeKrw else it.perNightFeeKrw,
                        passType = it.passType,
                        passCharge = passCharge?.let { c -> ChargeView.from(c) }
                    )
                },
                penaltyPoints = penaltyTotal,
                noteCount = notes.size,
                latestNotePreview = notes.firstOrNull()?.content,
                cells = cells
            )
        }.sortedWith { a, b -> koreanCollator.compare(a.name, b.name) }

        // Partner crew member rows (shared house): real names & bookings visible, NO passes/charges/notes
        val partnerBookingsByAccount = allActiveBookings
            .filter { it.participantAccount != null && it.bookingCrew.id != crewId }
            .groupBy { it.participantAccount!!.id!! }

        val partnerMemberRows = partnerBookingsByAccount.entries.map { (accountId, bookings) ->
            val sampleCrew = bookings.first().bookingCrew
            val partnerLink = linksByCrewId[sampleCrew.id]
            val name = profilesByAccountId[accountId]?.displayName ?: "회원 #$accountId"
            val cells = bookings.associate { b ->
                b.reservationDay.reservationDate.toString() to toCellView(b, charge = null, includePrivateDetails = false, today = nowKst.toLocalDate())
            }
            PartnerMemberMatrixRow(
                accountId = accountId,
                name = name,
                crewId = sampleCrew.id!!,
                crewName = sampleCrew.name,
                crewShortName = partnerLink?.effectiveDisplayLabel() ?: sampleCrew.name.take(4),
                crewColor = partnerLink?.badgeColor?.name ?: "EMERALD",
                cells = cells
            )
        }.sortedWith { a, b ->
            val byCrew = koreanCollator.compare(a.crewName, b.crewName)
            if (byCrew != 0) byCrew else koreanCollator.compare(a.name, b.name)
        }

        // External guest rows — sorted in Korean alphabetical (가나다) order
        val guestBookingsByGuest = allActiveBookings
            .filter { it.guest != null }
            .groupBy { it.guest!! }

        val guestRows = guestBookingsByGuest.entries.map { (guest, bookings) ->
            val latestBooking = bookings.maxByOrNull { it.createdAt ?: LocalDateTime.MIN }
            val inviterId = latestBooking?.requestedByAccount?.id
            val inviterName = inviterId?.let { profilesByAccountId[it]?.displayName } ?: "크루원"
            val guestCrew = latestBooking?.bookingCrew
            val guestCrewLink = guestCrew?.id?.let { linksByCrewId[it] }
            val cells = bookings.associate { b ->
                val isOwnCrewBooking = b.bookingCrew.id == crewId
                b.reservationDay.reservationDate.toString() to toCellView(
                    b,
                    if (isOwnCrewBooking) stayChargesByReservationId[b.id] else null,
                    includePrivateDetails = isOwnCrewBooking,
                    today = nowKst.toLocalDate()
                )
            }
            GuestMatrixRow(
                guestId = guest.id!!,
                guestCode = guest.publicCode ?: "",
                name = guest.name,
                maskedPhone = if (guestCrew?.id == crewId) maskPhone(guest.normalizedPhoneNumber) else null,
                phoneVerifiedAt = guest.phoneVerifiedAt.takeIf { guestCrew?.id == crewId },
                invitedByName = inviterName,
                crewId = guestCrew?.id,
                crewName = guestCrew?.name,
                crewShortName = guestCrewLink?.effectiveDisplayLabel(),
                crewColor = guestCrewLink?.badgeColor?.name,
                cells = cells
            )
        }.sortedWith { a, b -> koreanCollator.compare(a.name, b.name) }

        // Internal season-calendar events across connected crews
        val internalEvents = links.flatMap { link ->
            val cid = link.crew.id!!
            eventRepository.findSeasonCalendarEvents(
                crewId = cid,
                fromStart = from.atStartOfDay(),
                toEnd = to.plusDays(1).atStartOfDay().minusNanos(1)
            ).map { ev ->
                CalendarEventBanner(
                    eventId = ev.id!!,
                    publicCode = ev.publicCode ?: "",
                    title = ev.title,
                    activityType = ev.activityType,
                    startsAt = ev.startsAt,
                    endsAt = ev.endsAt ?: ev.startsAt,
                    crewId = cid,
                    crewShortName = link.effectiveDisplayLabel(),
                    crewColor = link.badgeColor.name
                )
            }
        }.distinctBy { it.eventId }.sortedBy { it.startsAt }

        val dayColumns = daysList.map { date ->
            val dayBookings = bookingsByDate[date].orEmpty()
            val cutoffKst = house.cancelCutoffDateTimeKst(date)
            val crewConfirmedCounts = links.associate { link ->
                val cid = link.crew.id!!
                cid to dayBookings.count { it.isConfirmed() && it.bookingCrew.id == cid }
            }
            val crewWaitingCounts = links.associate { link ->
                val cid = link.crew.id!!
                cid to dayBookings.count { it.isWaiting() && it.bookingCrew.id == cid }
            }
            MatrixDayColumn(
                date = date,
                pastCutoff = !ReservationSchedule.cancellationAllowed(house, date, nowKst),
                cancelCutoffAtKst = cutoffKst,
                confirmedCount = dayBookings.count { it.isConfirmed() },
                confirmedGuestCount = dayBookings.count { it.isConfirmed() && it.guest != null },
                waitingCount = dayBookings.count { it.isWaiting() },
                pendingApprovalCount = dayBookings.count { it.isPendingApproval() },
                crewConfirmedCounts = crewConfirmedCounts,
                crewWaitingCounts = crewWaitingCounts
            )
        }

        val passPlans = passPlanRepository.findAllByCrewIdOrderByActiveDescStartsOnDescIdDesc(crewId)
            .map { PassPlanView.from(it) }

        val connectedCrews = links.map { link ->
            MatrixCrewSummary(
                crewId = link.crew.id!!,
                crewName = link.crew.name,
                shortName = link.effectiveDisplayLabel(),
                badgeColor = link.badgeColor.name,
                role = link.role.name,
                guaranteedCapacity = link.guaranteedCapacity
            )
        }

        return MatrixView(
            crewId = crewId,
            crewName = crew.name,
            seasonHouseId = house.id!!,
            seasonHouseName = house.name,
            seasonHouseVersion = house.version,
            shared = links.size > 1,
            connectedCrews = connectedCrews,
            from = from,
            to = to,
            serverNowKst = nowKst,
            policy = PolicyView.from(house, actingLink),
            passPlans = passPlans,
            days = dayColumns,
            internalEvents = internalEvents,
            members = memberRows,
            partnerMembers = partnerMemberRows,
            guests = guestRows
        )
    }

    @Transactional
    fun updatePolicy(managerId: Long, crewId: Long, command: UpdatePolicyCommand): PolicyView {
        access.requireManager(managerId, crewId)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        val houseId = link.seasonHouse.id!!

        seasonHouseService.updateHousePolicy(
            managerId = managerId,
            seasonHouseId = houseId,
            command = SeasonHouseService.UpdateHousePolicyCommand(
                expectedVersion = command.expectedVersion,
                active = command.active,
                dailyCapacity = command.dailyCapacity,
                capacityLimited = command.capacityLimited,
                alwaysOpen = command.alwaysOpen,
                openDayOfWeek = command.openDayOfWeek,
                openTimeKst = command.openTimeKst,
                openOffsetDays = command.openOffsetDays,
                bookingWindowDays = command.bookingWindowDays,
                windowCountVersion = command.windowCountVersion,
                cancelCutoffMode = command.cancelCutoffMode,
                cancelCutoffDayOfWeek = command.cancelCutoffDayOfWeek,
                cancelCutoffDayOffset = command.cancelCutoffDayOffset,
                cancelCutoffTimeKst = command.cancelCutoffTimeKst,
                lateApplicationEnabled = command.lateApplicationEnabled,
                lateApplicationApprovalMode = command.lateApplicationApprovalMode,
                lateApplicationSameDayBlocked = command.lateApplicationSameDayBlocked,
                guestDailyCapacity = command.guestDailyCapacity,
                clearGuestDailyCapacity = command.clearGuestDailyCapacity == true
            )
        )
        if (command.teachingEnabled != null || command.guestEnabled != null ||
            command.guestApprovalMode != null || command.guestPerNightFeeKrw != null
        ) {
            seasonHouseService.updateCrewLink(
                managerId = managerId,
                seasonHouseId = houseId,
                targetCrewId = crewId,
                command = SeasonHouseService.UpdateHouseCrewLinkCommand(
                    teachingEnabled = command.teachingEnabled,
                    guestEnabled = command.guestEnabled,
                    guestApprovalMode = command.guestApprovalMode,
                    guestPerNightFeeKrw = command.guestPerNightFeeKrw
                )
            )
        }
        val refreshedLink = seasonHouseService.requireActiveLinkForCrew(crewId)
        return PolicyView.from(refreshedLink.seasonHouse, refreshedLink, exactCount = command.windowCountVersion == 2)
    }

    @Transactional(readOnly = true)
    fun listPassPlans(managerId: Long, crewId: Long): List<PassPlanView> {
        access.requireManager(managerId, crewId)
        return passPlanRepository.findAllByCrewIdOrderByActiveDescStartsOnDescIdDesc(crewId).map { PassPlanView.from(it) }
    }

    @Transactional
    fun createPassPlan(managerId: Long, crewId: Long, command: CreatePassPlanCommand): PassPlanView {
        access.requireManager(managerId, crewId)
        require(command.name.isNotBlank() && command.name.length <= 60) { "이용권 이름을 확인해 주세요." }
        require(!command.startsOn.isAfter(command.endsOn)) { "시작일은 종료일보다 이전이어야 합니다." }
        require(command.totalNights == null || command.totalNights in 1..366) { "이용 가능 박수는 1~366박 사이여야 합니다." }
        require(command.passFeeKrw >= 0 && command.perNightFeeKrw >= 0) { "금액은 0원 이상이어야 합니다." }
        val crew = crewRepository.findById(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        val saved = passPlanRepository.save(
            SeasonPassPlan(
                crew = crew,
                name = command.name.trim(),
                startsOn = command.startsOn,
                endsOn = command.endsOn,
                totalNights = command.totalNights,
                passFeeKrw = command.passFeeKrw,
                perNightFeeKrw = command.perNightFeeKrw,
                active = true
            )
        )
        return PassPlanView.from(saved)
    }

    @Transactional
    fun upsertCharge(managerId: Long, crewId: Long, command: UpsertChargeCommand): ChargeView {
        access.requireManager(managerId, crewId)
        val verifier = accountRepository.findById(managerId).orElseThrow { ResourceNotFoundException("Account not found") }
        val now = LocalDateTime.now(clock)

        val charge = when (command.chargeKind) {
            StayChargeKind.PASS_FEE -> {
                val passId = command.memberSeasonPassId ?: throw IllegalArgumentException("memberSeasonPassId가 필요합니다.")
                val pass = (if (command.checkExpectedPaymentStatus) passRepository.lockPass(passId) else passRepository.findById(passId))
                    .orElseThrow { ResourceNotFoundException("Season pass not found") }
                require(pass.membership.crew.id == crewId) { "해당 크루의 이용권이 아닙니다." }
                chargeRepository.findByMemberSeasonPassId(passId).orElseGet {
                    StayCharge(
                        chargeKind = StayChargeKind.PASS_FEE,
                        memberSeasonPass = pass,
                        amountKrw = command.amountKrw ?: pass.plan?.passFeeKrw ?: 0
                    )
                }
            }
            StayChargeKind.STAY_USAGE_FEE -> {
                val resId = command.reservationId ?: throw IllegalArgumentException("reservationId가 필요합니다.")
                val booking = bookingRepository.lockForCompletion(resId).orElseThrow { ResourceNotFoundException("Reservation not found") }
                require(booking.bookingCrew.id == crewId) { "해당 크루의 예약이 아닙니다." }
                val crewLink = seasonHouseService.findActiveLinkForCrew(crewId)
                val existing = chargeRepository.findByReservationId(resId).orElse(null)
                // Waiting and pending bookings owe nothing; only already settled history on them may be corrected.
                require(booking.isConfirmed() || (existing != null && existing.paymentStatus != StayChargeStatus.UNPAID &&
                        command.paymentStatus != StayChargeStatus.UNPAID)) {
                    ReservationBookingService.UNCONFIRMED_CHARGE_MESSAGE
                }
                (existing ?: run {
                    StayCharge(
                        chargeKind = StayChargeKind.STAY_USAGE_FEE,
                        reservation = booking,
                        amountKrw = command.amountKrw
                            ?: if (booking.guest != null) (crewLink?.guestPerNightFeeKrw ?: 0)
                            else if (booking.memberSeasonPass?.passType == com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.PAYG) crewLink?.paygPerNightFeeKrw ?: 0
                            else booking.memberSeasonPass?.perNightFeeKrw ?: 0
                    )
                })
            }
        }

        if (command.checkExpectedPaymentStatus) {
            val wasPersisted = charge.id != null
            val actualStatus = if (wasPersisted) charge.paymentStatus else null
            val actualUpdatedAt = charge.updatedAt?.truncatedTo(java.time.temporal.ChronoUnit.MICROS)
            if (actualStatus != command.expectedPaymentStatus || actualUpdatedAt != command.expectedUpdatedAt) {
                throw jakarta.persistence.OptimisticLockException("정산 정보가 변경되었습니다. 새로 조회해 주세요.")
            }
        }
        charge.updateSettlement(
            amountKrw = command.amountKrw,
            paymentStatus = command.paymentStatus,
            depositorName = if (command.preserveDetails) charge.depositorName else command.depositorName,
            note = if (command.preserveDetails) charge.note else command.note,
            verifier = verifier,
            now = now
        )
        val saved = chargeRepository.saveAndFlush(charge)
        return ChargeView.from(saved)
    }

    @Transactional(readOnly = true)
    fun listMemberNotes(managerId: Long, crewId: Long, membershipId: Long): List<ManagerNoteView> {
        access.requireManager(managerId, crewId)
        val membership = membershipRepository.findById(membershipId).orElseThrow { ResourceNotFoundException("Membership not found") }
        require(membership.crew.id == crewId) { "해당 크루의 멤버십이 아닙니다." }
        val notes = noteRepository.findAllByMembershipIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(membershipId)
        val authorIds = notes.mapNotNull { it.author.id }.toSet()
        val authorNames = if (authorIds.isEmpty()) emptyMap()
        else profileRepository.findByAccountIdIn(authorIds).associate { it.accountId to it.displayName }
        return notes.map { ManagerNoteView.from(it, authorNames[it.author.id] ?: "운영진") }
    }

    @Transactional
    fun addMemberNote(managerId: Long, crewId: Long, membershipId: Long, command: AddManagerNoteCommand): ManagerNoteView {
        access.requireManager(managerId, crewId)
        require(command.content.isNotBlank() && command.content.length <= 1000) { "메모 내용을 1~1000자 이내로 입력해 주세요." }
        require(command.penaltyDelta in -10..10) { "벌점 증감은 -10~10 사이여야 합니다." }
        val membership = membershipRepository.findById(membershipId).orElseThrow { ResourceNotFoundException("Membership not found") }
        require(membership.crew.id == crewId) { "해당 크루의 멤버십이 아닙니다." }
        val author = accountRepository.findById(managerId).orElseThrow { ResourceNotFoundException("Account not found") }
        val saved = noteRepository.save(
            CrewMemberManagerNote(
                membership = membership,
                category = command.category,
                occurredOn = command.occurredOn,
                penaltyDelta = command.penaltyDelta,
                content = command.content.trim(),
                author = author
            )
        )
        val authorName = profileRepository.findByAccount(author).orElse(null)?.displayName ?: "운영진"
        return ManagerNoteView.from(saved, authorName)
    }

    @Transactional(readOnly = true)
    fun memberNoteHistory(managerId: Long, crewId: Long, membershipId: Long, noteId: Long): List<RevisionView> {
        access.requireManager(managerId, crewId)
        val note = noteRepository.findById(noteId).orElse(null)
        if (note == null || note.deletedAt != null || note.membership.id != membershipId || note.membership.crew.id != crewId)
            throw ResourceNotFoundException("Note not found")
        return history.list(note = noteId)
    }

    @Transactional
    fun updateMemberNote(managerId: Long, crewId: Long, membershipId: Long, noteId: Long, content: String, expectedContent: String): ManagerNoteView {
        access.requireManager(managerId, crewId)
        require(content.isNotBlank() && content.length <= 1000) { "메모 내용을 1~1000자 이내로 입력해 주세요." }
        val note = noteRepository.findForUpdate(noteId).orElseThrow { ResourceNotFoundException("Note not found") }
        require(note.membership.id == membershipId && note.membership.crew.id == crewId) { "해당 크루원의 메모가 아닙니다." }
        if (note.deletedAt != null) throw ResourceNotFoundException("Note not found")
        if (note.content != expectedContent) throw org.springframework.dao.OptimisticLockingFailureException("Note changed")
        if (note.content != content.trim()) {
            history.record(managerId, note.content, content.trim(), note = noteId)
        }
        note.content = content.trim()
        noteRepository.saveAndFlush(note)
        auditRepository.save(ManagerActionLog(managerAccount = accountRepository.getReferenceById(managerId), targetAccount = note.membership.account,
            actionType = "MEMBER_NOTE_UPDATED", reason = "crew=$crewId membership=$membershipId note=$noteId"))
        val authorName = profileRepository.findByAccount(note.author).orElse(null)?.displayName ?: "운영진"
        return ManagerNoteView.from(note, authorName)
    }

    @Transactional
    fun deleteMemberNote(managerId: Long, crewId: Long, membershipId: Long, noteId: Long) {
        access.requireManager(managerId, crewId)
        val note = noteRepository.findForUpdate(noteId).orElseThrow { ResourceNotFoundException("Note not found") }
        require(note.membership.id == membershipId && note.membership.crew.id == crewId) { "해당 크루원의 메모가 아닙니다." }
        history.removeNote(noteId)
        note.softDelete(LocalDateTime.now(clock))
        noteRepository.save(note)
    }

    private fun toCellView(booking: ReservationBooking, charge: StayCharge?, includePrivateDetails: Boolean, today: LocalDate): MatrixCellView {
        return MatrixCellView(
            reservationId = booking.id!!,
            bookingCrewId = booking.bookingCrew.id,
            status = booking.status,
            stayCompleted = booking.isStayCompleted(today),
            waitlistPosition = booking.waitlistPosition,
            waitlistReason = booking.waitlistReason,
            quotaOverridden = booking.quotaOverridden,
            lateApplication = booking.lateApplication,
            teachingRequested = booking.teachingRequested,
            managerMemo = if (includePrivateDetails) booking.managerMemo else null,
            // An unpaid row on a booking that never got a seat is not a debt; keep only settled history.
            usageCharge = if (includePrivateDetails && (booking.isConfirmed() || charge?.paymentStatus != StayChargeStatus.UNPAID))
                charge?.let { ChargeView.from(it) } else null
        )
    }

    private fun maskPhone(normalized: String): String {
        // Redacted guests hold '#<id>' (PrivacyRetentionService): no phone digits left to show.
        if (normalized.startsWith("#")) return "****"
        val digits = normalized.replace(Regex("\\D"), "")
        return if (digits.length >= 4) "***-****-${digits.takeLast(4)}" else "****"
    }

    data class UpdatePolicyCommand(
        val expectedVersion: Long? = null,
        val active: Boolean? = null,
        val dailyCapacity: Int? = null,
        val capacityLimited: Boolean? = null,
        val teachingEnabled: Boolean? = null,
        val alwaysOpen: Boolean? = null,
        val openDayOfWeek: DayOfWeek? = null,
        val openTimeKst: LocalTime? = null,
        val openOffsetDays: Int? = null,
        val bookingWindowDays: Int? = null,
        val windowCountVersion: Int? = null,
        val cancelCutoffMode: CancelCutoffMode? = null,
        val cancelCutoffDayOfWeek: DayOfWeek? = null,
        val cancelCutoffDayOffset: Int? = null,
        val cancelCutoffTimeKst: LocalTime? = null,
        val lateApplicationEnabled: Boolean? = null,
        val lateApplicationApprovalMode: LateApplicationApprovalMode? = null,
        val lateApplicationSameDayBlocked: Boolean? = null,
        val guestEnabled: Boolean? = null,
        val guestApprovalMode: GuestApprovalMode? = null,
        val guestDailyCapacity: Int? = null,
        val clearGuestDailyCapacity: Boolean? = null,
        val guestPerNightFeeKrw: Int? = null
    )

    data class CreatePassPlanCommand(
        val name: String,
        val startsOn: LocalDate,
        val endsOn: LocalDate,
        val totalNights: Int?,
        val passFeeKrw: Int = 0,
        val perNightFeeKrw: Int = 0
    )

    data class UpsertChargeCommand(
        val chargeKind: StayChargeKind,
        val memberSeasonPassId: Long? = null,
        val reservationId: Long? = null,
        val amountKrw: Int? = null,
        val paymentStatus: StayChargeStatus,
        val depositorName: String? = null,
        val note: String? = null,
        val checkExpectedPaymentStatus: Boolean = false,
        val expectedPaymentStatus: StayChargeStatus? = null,
        val expectedUpdatedAt: LocalDateTime? = null,
        val preserveDetails: Boolean = false
    )

    data class AddManagerNoteCommand(
        val category: ManagerNoteCategory = ManagerNoteCategory.GENERAL,
        val occurredOn: LocalDate? = null,
        val penaltyDelta: Int = 0,
        val content: String
    )

    data class PolicyView(
        val active: Boolean,
        val dailyCapacity: Int,
        val capacityLimited: Boolean,
        val teachingEnabled: Boolean,
        val openDayOfWeek: DayOfWeek?,
        val openTimeKst: LocalTime?,
        val openOffsetDays: Int,
        val bookingWindowDays: Int,
        val cancelCutoffMode: CancelCutoffMode = CancelCutoffMode.STAY_DATE,
        val cancelCutoffDayOfWeek: DayOfWeek = DayOfWeek.FRIDAY,
        val cancelCutoffDayOffset: Int,
        val cancelCutoffTimeKst: LocalTime,
        val lateApplicationEnabled: Boolean = false,
        val lateApplicationApprovalMode: LateApplicationApprovalMode = LateApplicationApprovalMode.AUTO_APPROVE,
        val lateApplicationSameDayBlocked: Boolean = false,
        val guestEnabled: Boolean,
        val guestApprovalMode: GuestApprovalMode,
        val guestDailyCapacity: Int?,
        val guestPerNightFeeKrw: Int,
        val version: Long? = null
    ) {
        companion object {
            fun from(h: SeasonHouse, link: SeasonHouseCrew, exactCount: Boolean = false) = PolicyView(
                active = h.active,
                dailyCapacity = h.dailyCapacity,
                capacityLimited = h.capacityLimited,
                teachingEnabled = link.teachingEnabled,
                openDayOfWeek = h.openDayOfWeek,
                openTimeKst = h.openTimeKst,
                openOffsetDays = h.openOffsetDays,
                bookingWindowDays = if (exactCount) h.effectiveBookingWindowDays() else h.bookingWindowDays,
                cancelCutoffMode = h.cancelCutoffMode,
                cancelCutoffDayOfWeek = h.cancelCutoffDayOfWeek,
                cancelCutoffDayOffset = h.cancelCutoffDayOffset,
                cancelCutoffTimeKst = h.cancelCutoffTimeKst,
                lateApplicationEnabled = h.lateApplicationEnabled,
                lateApplicationApprovalMode = h.lateApplicationApprovalMode,
                lateApplicationSameDayBlocked = h.lateApplicationSameDayBlocked,
                guestEnabled = link.guestEnabled,
                guestApprovalMode = link.guestApprovalMode,
                guestDailyCapacity = h.guestDailyCapacity,
                guestPerNightFeeKrw = link.guestPerNightFeeKrw,
                version = h.version
            )
        }
    }

    data class PassPlanView(
        val id: Long,
        val name: String,
        val startsOn: LocalDate,
        val endsOn: LocalDate,
        val totalNights: Int?,
        val passFeeKrw: Int,
        val perNightFeeKrw: Int,
        val active: Boolean
    ) {
        companion object {
            fun from(p: SeasonPassPlan) = PassPlanView(
                id = p.id!!,
                name = p.name,
                startsOn = p.startsOn,
                endsOn = p.endsOn,
                totalNights = p.totalNights,
                passFeeKrw = p.passFeeKrw,
                perNightFeeKrw = p.perNightFeeKrw,
                active = p.active
            )
        }
    }

    data class ChargeView(
        val id: Long,
        val chargeKind: StayChargeKind,
        val memberSeasonPassId: Long?,
        val reservationId: Long?,
        val amountKrw: Int,
        val paymentStatus: StayChargeStatus,
        val depositorName: String?,
        val paidAt: LocalDateTime?,
        val note: String?,
        val updatedAt: LocalDateTime? = null
    ) {
        companion object {
            fun from(c: StayCharge) = ChargeView(
                id = c.id!!,
                chargeKind = c.chargeKind,
                memberSeasonPassId = c.memberSeasonPass?.id,
                reservationId = c.reservation?.id,
                amountKrw = c.amountKrw,
                paymentStatus = c.paymentStatus,
                depositorName = c.depositorName,
                paidAt = c.paidAt,
                note = c.note,
                updatedAt = c.updatedAt?.truncatedTo(java.time.temporal.ChronoUnit.MICROS)
            )
        }
    }

    data class ManagerNoteView(
        val id: Long,
        val membershipId: Long,
        val category: ManagerNoteCategory,
        val occurredOn: LocalDate?,
        val penaltyDelta: Int,
        val content: String,
        val authorName: String,
        val createdAt: LocalDateTime?
    ) {
        companion object {
            fun from(n: CrewMemberManagerNote, authorName: String) = ManagerNoteView(
                id = n.id!!,
                membershipId = n.membership.id!!,
                category = n.category,
                occurredOn = n.occurredOn,
                penaltyDelta = n.penaltyDelta,
                content = n.content,
                authorName = authorName,
                createdAt = n.createdAt
            )
        }
    }

    data class PassCellSummary(
        val passId: Long,
        val planId: Long?,
        val name: String,
        val startsOn: LocalDate,
        val endsOn: LocalDate,
        val totalNights: Int?,
        val usedNights: Long,
        val reservedNights: Long,
        val remainingNights: Long?,
        val perNightFeeKrw: Int,
        val passCharge: ChargeView?,
        val passType: com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType = com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.ALLOWANCE
    )

    data class MatrixCellView(
        val reservationId: Long,
        val status: ReservationStatus,
        val stayCompleted: Boolean,
        val waitlistPosition: Int?,
        val waitlistReason: WaitlistReason? = null,
        val quotaOverridden: Boolean = false,
        val lateApplication: Boolean = false,
        val teachingRequested: Boolean,
        val managerMemo: String?,
        val usageCharge: ChargeView?,
        val bookingCrewId: Long? = null
    )

    data class MemberMatrixRow(
        val membershipId: Long,
        val accountId: Long,
        val name: String,
        val studentNumber: String?,
        val role: String,
        val pass: PassCellSummary?,
        val penaltyPoints: Int,
        val noteCount: Int,
        val latestNotePreview: String?,
        val cells: Map<String, MatrixCellView>
    )

    data class PartnerMemberMatrixRow(
        val accountId: Long,
        val name: String,
        val crewId: Long,
        val crewName: String,
        val crewShortName: String,
        val crewColor: String,
        val cells: Map<String, MatrixCellView>
    )

    data class GuestMatrixRow(
        val guestId: Long,
        val guestCode: String,
        val name: String,
        val maskedPhone: String?,
        val phoneVerifiedAt: LocalDateTime?,
        val invitedByName: String,
        val crewId: Long? = null,
        val crewName: String? = null,
        val crewShortName: String? = null,
        val crewColor: String? = null,
        val cells: Map<String, MatrixCellView>
    )

    data class CalendarEventBanner(
        val eventId: Long,
        val publicCode: String,
        val title: String,
        val activityType: String?,
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime,
        val crewId: Long? = null,
        val crewShortName: String? = null,
        val crewColor: String? = null
    )

    data class MatrixCrewSummary(
        val crewId: Long,
        val crewName: String,
        val shortName: String,
        val badgeColor: String,
        val role: String,
        val guaranteedCapacity: Int
    )

    data class MatrixDayColumn(
        val date: LocalDate,
        val pastCutoff: Boolean,
        val cancelCutoffAtKst: LocalDateTime,
        val confirmedCount: Int,
        val confirmedGuestCount: Int,
        val waitingCount: Int,
        val pendingApprovalCount: Int,
        val crewConfirmedCounts: Map<Long, Int> = emptyMap(),
        val crewWaitingCounts: Map<Long, Int> = emptyMap()
    )

    data class MatrixView(
        val crewId: Long,
        val crewName: String,
        val seasonHouseId: Long,
        val seasonHouseName: String,
        val seasonHouseVersion: Long,
        val shared: Boolean,
        val connectedCrews: List<MatrixCrewSummary>,
        val from: LocalDate,
        val to: LocalDate,
        val serverNowKst: LocalDateTime,
        val policy: PolicyView,
        val passPlans: List<PassPlanView>,
        val days: List<MatrixDayColumn>,
        val internalEvents: List<CalendarEventBanner>,
        val members: List<MemberMatrixRow>,
        val partnerMembers: List<PartnerMemberMatrixRow> = emptyList(),
        val guests: List<GuestMatrixRow>
    )
}
