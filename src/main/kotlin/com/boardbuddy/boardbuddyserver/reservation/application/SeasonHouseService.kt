package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.FlagException
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseBadgeColor
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseRepository
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@Service
class SeasonHouseService(
    private val seasonHouseRepository: SeasonHouseRepository,
    private val seasonHouseCrewRepository: SeasonHouseCrewRepository,
    private val crewRepository: CoreCrewRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val accountRepository: AccountRepository,
    private val bookingRepository: ReservationBookingRepository,
    private val auditRepository: ManagerActionLogRepository,
    private val notificationMessages: NotificationMessageRepository,
    private val notificationTargets: NotificationAccountTargetRepository,
    private val clock: Clock,
    private val cancellations: ReservationCancellationService,
    private val flags: FeatureFlags? = null
) {

    fun touchHouse(house: SeasonHouse, accountId: Long, now: LocalDateTime = LocalDateTime.now(clock)) {
        house.updatedByAccountId = accountId
        // Always dirty the house after a link-only write, even with a fixed/coarse clock,
        // so @Version advances once for every validated edit.
        house.updatedAt = if (house.updatedAt != null && !now.isAfter(house.updatedAt))
            house.updatedAt!!.plusNanos(1_000) else now
    }

    fun findActiveLinkForCrew(crewId: Long): SeasonHouseCrew? {
        return seasonHouseCrewRepository.findByCrewIdAndStatus(crewId, SeasonHouseCrewStatus.ACTIVE).orElse(null)
    }

    fun lockActiveLinkForCrew(crewId: Long): SeasonHouseCrew =
        seasonHouseCrewRepository.lockActiveForCrewId(crewId)
            .orElseThrow { ResourceNotFoundException("이 크루에 연결된 시즌방이 없습니다.") }

    fun requireActiveLinkForCrew(crewId: Long): SeasonHouseCrew {
        return findActiveLinkForCrew(crewId)
            ?: throw ResourceNotFoundException("이 크루에 연결된 시즌방이 없습니다.")
    }

    fun activeLinksForHouse(seasonHouseId: Long): List<SeasonHouseCrew> {
        return seasonHouseCrewRepository.findAllBySeasonHouseIdAndStatusOrderByIdAsc(
            seasonHouseId,
            SeasonHouseCrewStatus.ACTIVE
        )
    }

    fun guaranteedCapacityMap(seasonHouseId: Long): Map<Long, Int> {
        return activeLinksForHouse(seasonHouseId)
            .mapNotNull { link -> link.crew.id?.let { it to link.guaranteedCapacity } }
            .toMap()
    }

    fun canManageHouse(account: Account, seasonHouseId: Long): Boolean {
        if (account.isPlatformAdmin) return true
        val accountId = account.id ?: return false
        val houseCrewIds = seasonHouseCrewRepository.findActiveCrewIdsBySeasonHouseId(seasonHouseId).toSet()
        if (houseCrewIds.isEmpty()) return false
        return membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .any { it.crew.id in houseCrewIds && it.hasManagerAccess() }
    }

    fun requireHouseManager(accountId: Long, seasonHouseId: Long): ManagerHouseContext {
        val account = accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val house = seasonHouseRepository.findById(seasonHouseId)
            .orElseThrow { ResourceNotFoundException("시즌방을 찾을 수 없습니다.") }
        val links = activeLinksForHouse(seasonHouseId)
        val linksByCrewId = links.associateBy { it.crew.id }
        val membership = membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .firstOrNull { it.crew.id in linksByCrewId && it.hasManagerAccess() }
        if (!account.isPlatformAdmin && membership == null) {
            throw ForbiddenException("이 시즌방에 연결된 크루의 운영진만 관리할 수 있습니다.")
        }
        val actingLink = membership?.crew?.id?.let { linksByCrewId[it] } ?: links.firstOrNull()
        return ManagerHouseContext(account, house, actingLink, links)
    }

    fun requireHouseMember(accountId: Long, seasonHouseId: Long): MemberHouseContext {
        val account = accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val house = seasonHouseRepository.findById(seasonHouseId)
            .orElseThrow { ResourceNotFoundException("시즌방을 찾을 수 없습니다.") }
        val links = activeLinksForHouse(seasonHouseId)
        val linksByCrewId = links.associateBy { it.crew.id }
        val membership = membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .firstOrNull { it.crew.id in linksByCrewId }
        if (!account.isPlatformAdmin && membership == null) {
            throw ForbiddenException("이 시즌방을 사용하는 크루의 부원만 접근할 수 있습니다.")
        }
        val actingLink = membership?.crew?.id?.let { linksByCrewId[it] } ?: links.firstOrNull()
            ?: throw ResourceNotFoundException("시즌방에 연결된 활성 크루가 없습니다.")
        return MemberHouseContext(account, house, actingLink, links, account.isPlatformAdmin || (membership?.hasManagerAccess() == true))
    }

    @Transactional(readOnly = true)
    fun getHouseForCrew(accountId: Long, crewId: Long): SeasonHouseDetailView? {
        val account = accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val isMember = account.isPlatformAdmin || membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .any { it.crew.id == crewId }
        if (!isMember) throw ForbiddenException("소속 크루의 부원만 조회할 수 있습니다.")
        val link = findActiveLinkForCrew(crewId) ?: return null
        val house = link.seasonHouse
        val links = activeLinksForHouse(house.id!!)
        return toDetailView(house, links, link, canManageHouse(account, house.id!!), account.isPlatformAdmin)
    }

    @Transactional(readOnly = true)
    fun getHouse(accountId: Long, seasonHouseId: Long): SeasonHouseDetailView {
        val ctx = requireHouseMember(accountId, seasonHouseId)
        return toDetailView(ctx.house, ctx.links, ctx.actingLink, ctx.canManage, ctx.account.isPlatformAdmin)
    }

    @Transactional
    fun createHouseForCrew(
        managerId: Long,
        crewId: Long,
        command: CreateSeasonHouseCommand
    ): SeasonHouseDetailView {
        val account = accountRepository.findById(managerId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
        val isManager = account.isPlatformAdmin || membershipRepository.findAllByAccountIdAndStatus(managerId, CrewMembershipStatus.ACTIVE)
            .any { it.crew.id == crewId && it.hasManagerAccess() }
        if (!isManager) throw ForbiddenException("크루 운영진만 시즌방을 생성할 수 있습니다.")
        if (findActiveLinkForCrew(crewId) != null) {
            throw SeasonHouseConflictException("이미 연결된 활성 시즌방이 있습니다.", code = "ALREADY_HAS_SEASON_HOUSE")
        }
        val trimmedName = command.name.trim()
        require(trimmedName.isNotEmpty() && trimmedName.length <= 80) { "시즌방 이름은 1~80자 사이여야 합니다." }
        require(command.dailyCapacity > 0) { "일일 정원은 1명 이상이어야 합니다." }

        val house = seasonHouseRepository.saveAndFlush(
            SeasonHouse(
                name = trimmedName,
                active = true,
                dailyCapacity = command.dailyCapacity,
                capacityLimited = command.capacityLimited,
                // Weekly opening by default; always-open booking is a choice, not the starting point.
                openDayOfWeek = DayOfWeek.WEDNESDAY,
                openTimeKst = LocalTime.of(20, 0),
                updatedByAccountId = managerId
            )
        )
        val link = seasonHouseCrewRepository.saveAndFlush(
            SeasonHouseCrew(
                seasonHouse = house,
                crew = crew,
                role = SeasonHouseCrewRole.OWNER,
                status = SeasonHouseCrewStatus.ACTIVE,
                guaranteedCapacity = 0,
                displayLabel = command.displayLabel?.trim()?.takeIf { it.isNotEmpty() }?.take(12),
                badgeColor = command.badgeColor ?: SeasonHouseBadgeColor.BLUE,
                joinedAt = LocalDateTime.now(clock)
            )
        )
        auditRepository.save(
            ManagerActionLog(
                managerAccount = account,
                seasonHouseId = house.id,
                actionType = "SEASON_HOUSE_CREATED",
                reason = "house=${house.id} crew=$crewId name=${house.name} cap=${house.dailyCapacity}"
            )
        )
        return toDetailView(house, listOf(link), link, canManage = true, platformAdmin = account.isPlatformAdmin)
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun updateHousePolicy(
        managerId: Long,
        seasonHouseId: Long,
        command: UpdateHousePolicyCommand
    ): SeasonHouseDetailView {
        val house = seasonHouseRepository.findForUpdate(seasonHouseId)
            .orElseThrow { ResourceNotFoundException("시즌방을 찾을 수 없습니다.") }
        val ctx = requireHouseManager(managerId, seasonHouseId)

        if (command.expectedVersion != null && house.version != command.expectedVersion) {
            throw SeasonHouseConflictException(
                message = "다른 운영진이 방금 시즌방 설정을 변경했습니다. 최신 설정을 불러온 뒤 다시 저장해 주세요.",
                code = "VERSION_CONFLICT",
                details = mapOf("currentVersion" to house.version)
            )
        }

        val links = activeLinksForHouse(seasonHouseId)
        val totalGuaranteed = links.sumOf { it.guaranteedCapacity }
        val savedWindowCount = house.effectiveBookingWindowDays()

        command.name?.let { raw ->
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty() && trimmed.length <= 80) { "시즌방 이름은 1~80자 사이여야 합니다." }
            house.name = trimmed
        }
        command.active?.let { house.active = it }
        command.dailyCapacity?.let { cap ->
            require(cap > 0) { "일일 정원은 1명 이상이어야 합니다." }
            require(cap >= totalGuaranteed) {
                "일일 총 정원(${cap}명)은 연결된 크루 보장석 합계(${totalGuaranteed}명)보다 작을 수 없습니다."
            }
            if (house.guestDailyCapacity != null && house.guestDailyCapacity!! > cap) {
                house.guestDailyCapacity = cap
            }
            house.dailyCapacity = cap
        }
        command.capacityLimited?.let { house.capacityLimited = it }

        if (command.alwaysOpen == true) {
            house.openDayOfWeek = null
            house.openTimeKst = null
        } else if (command.openDayOfWeek != null || command.openTimeKst != null) {
            require(command.openDayOfWeek != null && command.openTimeKst != null) {
                "자동 오픈 요일과 시각을 함께 지정해 주세요."
            }
            house.openDayOfWeek = command.openDayOfWeek
            house.openTimeKst = command.openTimeKst
        }

        command.openOffsetDays?.let { require(it >= 0) { "사전 오픈 일수는 0 이상이어야 합니다." }; house.openOffsetDays = it }
        command.bookingWindowDays?.let {
            val preserveLegacyMaximum = command.windowCountVersion == 2 && it == 367 && savedWindowCount == 367 &&
                house.windowCountVersion == 1 && house.openDayOfWeek == null && house.openTimeKst == null
            if (!preserveLegacyMaximum) {
                require(it in 0..366) { "예약 가능 기간은 0~366일이어야 합니다." }
                require(command.windowCountVersion == null || command.windowCountVersion in 1..2) { "지원하지 않는 일수 계산 방식입니다." }
                house.bookingWindowDays = it
                house.windowCountVersion = command.windowCountVersion ?: house.windowCountVersion
            }
        }
        command.cancelCutoffMode?.let { house.cancelCutoffMode = it }
        command.cancelCutoffDayOfWeek?.let { house.cancelCutoffDayOfWeek = it }
        command.cancelCutoffDayOffset?.let { require(it in -7..1) { "취소 마감 기준일 오프셋은 -7~1일 사이여야 합니다." }; house.cancelCutoffDayOffset = it }
        command.cancelCutoffTimeKst?.let { house.cancelCutoffTimeKst = it }
        if (command.lateApplicationEnabled == true && !house.lateApplicationEnabled) {
            if (flags?.isEnabled(ReleaseFlags.SEASON_LATE_APPLICATION) != true) throw FlagException(404, "FEATURE_NOT_AVAILABLE")
        }
        command.lateApplicationEnabled?.let { house.lateApplicationEnabled = it }
        command.lateApplicationApprovalMode?.let { house.lateApplicationApprovalMode = it }
        command.lateApplicationSameDayBlocked?.let { house.lateApplicationSameDayBlocked = it }

        if (command.clearGuestDailyCapacity) {
            house.guestDailyCapacity = null
        } else if (command.guestDailyCapacity != null) {
            require(command.guestDailyCapacity in 0..house.dailyCapacity) {
                "게스트 일일 정원은 0 이상 일일 총 정원(${house.dailyCapacity}명) 이하이어야 합니다."
            }
            house.guestDailyCapacity = command.guestDailyCapacity
        }

        touchHouse(house, managerId)
        val saved = seasonHouseRepository.saveAndFlush(house)

        val actingCrewName = ctx.actingLink?.crew?.name ?: "운영진"
        auditRepository.save(
            ManagerActionLog(
                managerAccount = ctx.account,
                seasonHouseId = saved.id,
                actionType = "SEASON_HOUSE_POLICY_UPDATED",
                reason = "house=${saved.id} crew=${ctx.actingLink?.crew?.id} cap=${saved.dailyCapacity} open=${saved.openDayOfWeek}@${saved.openTimeKst} cutoff=${saved.cancelCutoffMode}/${saved.cancelCutoffDayOfWeek}/${saved.cancelCutoffDayOffset}d/${saved.cancelCutoffTimeKst} late=${saved.lateApplicationEnabled}/${saved.lateApplicationApprovalMode}/sameDayBlocked=${saved.lateApplicationSameDayBlocked}"
            )
        )
        notifyPartnerCrewManagers(
            house = saved,
            links = links,
            actingCrewId = ctx.actingLink?.crew?.id,
            actingAccount = ctx.account,
            type = "SEASON_HOUSE_POLICY_CHANGED",
            title = "공동 시즌방 설정이 변경되었어요",
            body = "$actingCrewName 운영진이 '${saved.name}'의 공통 설정(총 정원 ${saved.dailyCapacity}명 등)을 변경했습니다."
        )
        return toDetailView(saved, links, ctx.actingLink, canManage = true, platformAdmin = ctx.account.isPlatformAdmin)
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun updateCrewLink(
        managerId: Long,
        seasonHouseId: Long,
        targetCrewId: Long,
        command: UpdateHouseCrewLinkCommand
    ): SeasonHouseDetailView {
        val house = seasonHouseRepository.findForUpdate(seasonHouseId)
            .orElseThrow { ResourceNotFoundException("시즌방을 찾을 수 없습니다.") }
        val ctx = requireHouseManager(managerId, seasonHouseId)
        if (command.expectedVersion != null && house.version != command.expectedVersion) {
            throw SeasonHouseConflictException(
                message = "다른 운영진이 방금 시즌방 설정을 변경했습니다. 최신 설정을 불러온 뒤 다시 저장해 주세요.",
                code = "VERSION_CONFLICT",
                details = mapOf("currentVersion" to house.version)
            )
        }
        val links = activeLinksForHouse(seasonHouseId)
        val target = links.firstOrNull { it.crew.id == targetCrewId }
            ?: throw ResourceNotFoundException("이 시즌방에 연결된 크루를 찾을 수 없습니다.")

        val isOwnCrew = ctx.account.isPlatformAdmin || ctx.actingLink?.crew?.id == targetCrewId
        val touchesCrewPrivateOptions = command.teachingEnabled != null ||
            command.guestEnabled != null ||
            command.guestApprovalMode != null ||
            command.guestPerNightFeeKrw != null || command.paygPerNightFeeKrw != null
        if (touchesCrewPrivateOptions && !isOwnCrew) {
            throw ForbiddenException("강습·게스트 예약 및 요금 설정은 해당 크루 운영진만 변경할 수 있습니다.")
        }

        val oldPaygFee = target.paygPerNightFeeKrw
        val oldLabel = target.displayLabel
        val oldColor = target.badgeColor
        val oldGuaranteed = target.guaranteedCapacity
        command.guaranteedCapacity?.let { newCap ->
            require(newCap >= 0) { "크루 보장석은 0 이상이어야 합니다." }
            val otherSum = links.filter { it.id != target.id }.sumOf { it.guaranteedCapacity }
            require(otherSum + newCap <= house.dailyCapacity) {
                "모든 크루의 보장석 합계(${otherSum + newCap}명)는 방 총 정원(${house.dailyCapacity}명)을 넘을 수 없습니다."
            }
            target.guaranteedCapacity = newCap
        }
        if (command.clearDisplayLabel) {
            target.displayLabel = null
        } else if (command.displayLabel != null) {
            val trimmed = command.displayLabel.trim()
            require(trimmed.length <= 12) { "캘린더 약칭은 최대 12자까지 입력할 수 있습니다." }
            target.displayLabel = trimmed.ifEmpty { null }
        }
        command.badgeColor?.let { target.badgeColor = it }
        command.teachingEnabled?.let { target.teachingEnabled = it }
        command.guestEnabled?.let { target.guestEnabled = it }
        command.guestApprovalMode?.let { target.guestApprovalMode = it }
        command.guestPerNightFeeKrw?.let { fee ->
            require(fee >= 0) { "게스트 1박 요금은 0원 이상이어야 합니다." }
            target.guestPerNightFeeKrw = fee
        }

        command.paygPerNightFeeKrw?.let { fee ->
            require(fee >= 0) { "방문형 1박 요금은 0원 이상이어야 합니다." }
            target.paygPerNightFeeKrw = fee
        }
        seasonHouseCrewRepository.saveAndFlush(target)
        touchHouse(house, managerId)
        val savedHouse = seasonHouseRepository.saveAndFlush(house)

        auditRepository.save(
            ManagerActionLog(
                managerAccount = ctx.account,
                seasonHouseId = savedHouse.id,
                actionType = "SEASON_HOUSE_CREW_LINK_UPDATED",
                reason = "house=${savedHouse.id} targetCrew=$targetCrewId guaranteed=$oldGuaranteed->${target.guaranteedCapacity} label=${target.displayLabel} color=${target.badgeColor} paygNightFee=$oldPaygFee->${target.paygPerNightFeeKrw}"
            )
        )
        if (oldGuaranteed != target.guaranteedCapacity || oldLabel != target.displayLabel || oldColor != target.badgeColor) {
            val actingCrewName = ctx.actingLink?.crew?.name ?: "운영진"
            notifyPartnerCrewManagers(
                house = savedHouse,
                links = links,
                actingCrewId = ctx.actingLink?.crew?.id,
                actingAccount = ctx.account,
                type = if (oldGuaranteed != target.guaranteedCapacity) "SEASON_HOUSE_QUOTA_CHANGED" else "SEASON_HOUSE_CREW_DISPLAY_CHANGED",
                title = "공동 시즌방 크루 설정이 변경되었어요",
                body = "$actingCrewName 운영진이 '${target.crew.name}'의 보장석/캘린더 표시를 변경했습니다 (보장석 ${oldGuaranteed}→${target.guaranteedCapacity})."
            )
        }
        return toDetailView(savedHouse, links, ctx.actingLink, canManage = true, platformAdmin = ctx.account.isPlatformAdmin)
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun disconnectCrew(
        managerId: Long,
        seasonHouseId: Long,
        targetCrewId: Long,
        cancelFutureBookings: Boolean = false,
        expectedVersion: Long? = null
    ): SeasonHouseDetailView {
        val house = seasonHouseRepository.findForUpdate(seasonHouseId)
            .orElseThrow { ResourceNotFoundException("시즌방을 찾을 수 없습니다.") }
        val ctx = requireHouseManager(managerId, seasonHouseId)
        require(expectedVersion != null) { "연결 해제에는 현재 시즌방 버전이 필요합니다." }
        if (house.version != expectedVersion) {
            throw SeasonHouseConflictException("다른 운영진이 설정을 변경했습니다. 다시 불러온 후 연결을 해제해 주세요.", "VERSION_CONFLICT", mapOf("currentVersion" to house.version))
        }
        val links = activeLinksForHouse(seasonHouseId)
        if (links.size <= 1) {
            throw IllegalStateException("시즌방에는 최소 1개의 활성 크루가 연결되어 있어야 합니다.")
        }
        val target = links.firstOrNull { it.crew.id == targetCrewId }
            ?: throw ResourceNotFoundException("이 시즌방에 연결된 크루를 찾을 수 없습니다.")

        val isSelfLeave = ctx.actingLink?.crew?.id == targetCrewId
        val isOwner = ctx.account.isPlatformAdmin || ctx.actingLink?.role == SeasonHouseCrewRole.OWNER
        if (!isSelfLeave && !isOwner) {
            throw ForbiddenException("다른 크루의 연결 해제는 대표(OWNER) 크루 운영진만 처리할 수 있습니다.")
        }

        lockActiveLinkForCrew(targetCrewId)
        val today = LocalDate.now(clock)
        // Lock in a stable order before loading booking entities so completed/canceled
        // state is read after any in-flight day mutation has committed.
        val affectedDayIds = (bookingRepository.findUpcomingActiveDayIdsForHouseAndCrew(seasonHouseId, targetCrewId, today) +
            bookingRepository.findUpcomingWaitingDayIds(seasonHouseId, today)).distinct().sorted()
        affectedDayIds.forEach { cancellations.lockDay(it) }
        val upcoming = bookingRepository.findUpcomingActiveBookingsForHouseAndCrew(seasonHouseId, targetCrewId, today)
            .filterNot { it.stayCompleted }
        if (upcoming.isNotEmpty() && !cancelFutureBookings) {
            throw SeasonHouseConflictException(
                message = "해당 크루의 예정된 숙박 예약이 ${upcoming.size}건 남아 있습니다. 예약 일괄 취소를 확인한 뒤 연결을 해제해 주세요.",
                code = "UPCOMING_BOOKINGS_EXIST",
                details = mapOf("upcomingBookingCount" to upcoming.size)
            )
        }

        val now = LocalDateTime.now(clock)
        val remainingQuotas = links.filter { it.id != target.id }.associate { it.crew.id!! to it.guaranteedCapacity }
        val bookingsByDay = upcoming.groupBy { it.reservationDay.id!! }
        affectedDayIds.forEach { dayId ->
            val bookings = bookingsByDay[dayId].orEmpty()
            val day = cancellations.lockDay(dayId)
            val ids = bookings.mapNotNull { booking ->
                day.findBooking(booking.id!!).orElse(null)?.takeIf { it.isActive() && !it.stayCompleted }?.id
            }
            cancellations.cancelLocked(day, ids, ctx.account, true, remainingQuotas, remainingQuotas.keys)
        }
        if (upcoming.isNotEmpty()) {
            val affectedAccounts = upcoming
                .map { it.participantAccount ?: it.requestedByAccount }
                .distinctBy { it.id }
            if (affectedAccounts.isNotEmpty()) {
                val msg = notificationMessages.save(
                    NotificationMessage(
                        type = "SEASON_HOUSE_DISCONNECTED",
                        senderType = NotificationSenderType.MANAGER,
                        senderAccount = ctx.account,
                        title = "공동 시즌방 연결 해제로 예약이 취소되었어요",
                        body = "'${house.name}' 시즌방 연결 해제로 인해 예정되어 있던 ${target.crew.name} 숙박 예약이 취소되었습니다.",
                        actionUrl = "?view=my_reservations",
                        publishedAt = now,
                        channels = linkedSetOf(NotificationChannel.IN_APP)
                    )
                )
                affectedAccounts.forEach { notificationTargets.save(NotificationAccountTarget(msg, it)) }
            }
        }

        if (isSelfLeave) target.leave(now) else target.remove(now)
        seasonHouseCrewRepository.saveAndFlush(target)

        val remaining = links.filter { it.id != target.id }
        if (target.role == SeasonHouseCrewRole.OWNER && remaining.isNotEmpty()) {
            remaining.first().role = SeasonHouseCrewRole.OWNER
            seasonHouseCrewRepository.saveAndFlush(remaining.first())
        }

        touchHouse(house, managerId, now)
        val savedHouse = seasonHouseRepository.saveAndFlush(house)

        auditRepository.save(
            ManagerActionLog(
                managerAccount = ctx.account,
                seasonHouseId = savedHouse.id,
                actionType = if (isSelfLeave) "SEASON_HOUSE_CREW_LEFT" else "SEASON_HOUSE_CREW_REMOVED",
                reason = "house=${savedHouse.id} targetCrew=$targetCrewId canceledBookings=${upcoming.size}"
            )
        )
        notifyPartnerCrewManagers(
            house = savedHouse,
            links = remaining,
            actingCrewId = ctx.actingLink?.crew?.id,
            actingAccount = ctx.account,
            type = "SEASON_HOUSE_CREW_DISCONNECTED",
            title = "공동 시즌방 참여 크루가 변경되었어요",
            body = "'${target.crew.name}' 크루가 '${savedHouse.name}' 시즌방 연결에서 해제되었습니다."
        )

        val nextActingLink = remaining.firstOrNull { it.crew.id == ctx.actingLink?.crew?.id } ?: remaining.firstOrNull()
        return toDetailView(savedHouse, remaining, nextActingLink.takeIf { !isSelfLeave }, canManage = canManageHouse(ctx.account, savedHouse.id!!), platformAdmin = ctx.account.isPlatformAdmin)
    }

    fun notifyPartnerCrewManagers(
        house: SeasonHouse,
        links: List<SeasonHouseCrew>,
        actingCrewId: Long?,
        actingAccount: Account,
        type: String,
        title: String,
        body: String
    ) {
        val partnerCrewIds = links.mapNotNull { it.crew.id }.filter { it != actingCrewId }
        if (partnerCrewIds.isEmpty()) return
        val recipients = partnerCrewIds.flatMap { cid ->
            membershipRepository.findAllByCrewIdAndStatus(cid, CrewMembershipStatus.ACTIVE)
                .filter { it.hasManagerAccess() }
                .map { it.account }
        }.distinctBy { it.id }.filter { it.id != actingAccount.id }
        if (recipients.isEmpty()) return

        val message = notificationMessages.save(
            NotificationMessage(
                type = type,
                senderType = NotificationSenderType.MANAGER,
                senderAccount = actingAccount,
                title = title.take(120),
                body = body.take(1000),
                actionUrl = "?view=season_house_settings",
                publishedAt = LocalDateTime.now(clock),
                channels = linkedSetOf(NotificationChannel.IN_APP)
            )
        )
        recipients.forEach { notificationTargets.save(NotificationAccountTarget(message, it)) }
    }

    fun toDetailView(
        house: SeasonHouse,
        links: List<SeasonHouseCrew>,
        actingLink: SeasonHouseCrew?,
        canManage: Boolean,
        platformAdmin: Boolean = false
    ): SeasonHouseDetailView {
        val totalGuaranteed = links.sumOf { it.guaranteedCapacity }
        return SeasonHouseDetailView(
            seasonHouseId = house.id!!,
            publicCode = house.publicCode ?: "",
            name = house.name,
            active = house.active,
            shared = links.size > 1,
            version = house.version,
            canManage = canManage,
            myCrewId = actingLink?.crew?.id,
            myCrewRole = actingLink?.role,
            dailyCapacity = house.dailyCapacity,
            capacityLimited = house.capacityLimited,
            totalGuaranteedCapacity = totalGuaranteed,
            sharedPoolCapacity = maxOf(0, house.dailyCapacity - totalGuaranteed),
            openDayOfWeek = house.openDayOfWeek,
            openTimeKst = house.openTimeKst,
            openOffsetDays = house.openOffsetDays,
            bookingWindowDays = house.bookingWindowDays,
            cancelCutoffMode = house.cancelCutoffMode,
            cancelCutoffDayOfWeek = house.cancelCutoffDayOfWeek,
            cancelCutoffDayOffset = house.cancelCutoffDayOffset,
            cancelCutoffTimeKst = house.cancelCutoffTimeKst,
            guestDailyCapacity = house.guestDailyCapacity,
            lateApplicationEnabled = house.lateApplicationEnabled,
            lateApplicationApprovalMode = house.lateApplicationApprovalMode,
            lateApplicationSameDayBlocked = house.lateApplicationSameDayBlocked,
            crews = links.map { link ->
                ConnectedCrewView(
                    linkId = link.id!!,
                    crewId = link.crew.id!!,
                    crewCode = link.crew.publicCode ?: "",
                    crewName = link.crew.name,
                    displayLabel = link.displayLabel,
                    effectiveShortName = link.effectiveDisplayLabel(),
                    badgeColor = link.badgeColor,
                    role = link.role,
                    guaranteedCapacity = link.guaranteedCapacity,
                    teachingEnabled = link.teachingEnabled.takeIf { platformAdmin || link.crew.id == actingLink?.crew?.id },
                    guestEnabled = link.guestEnabled.takeIf { platformAdmin || link.crew.id == actingLink?.crew?.id },
                    guestApprovalMode = link.guestApprovalMode.takeIf { platformAdmin || link.crew.id == actingLink?.crew?.id },
                    guestPerNightFeeKrw = link.guestPerNightFeeKrw.takeIf { platformAdmin || link.crew.id == actingLink?.crew?.id },
                    paygPerNightFeeKrw = link.paygPerNightFeeKrw.takeIf { platformAdmin || link.crew.id == actingLink?.crew?.id },
                    joinedAt = link.joinedAt
                )
            }
        )
    }

    data class ManagerHouseContext(
        val account: Account,
        val house: SeasonHouse,
        val actingLink: SeasonHouseCrew?,
        val links: List<SeasonHouseCrew>
    )

    data class MemberHouseContext(
        val account: Account,
        val house: SeasonHouse,
        val actingLink: SeasonHouseCrew,
        val links: List<SeasonHouseCrew>,
        val canManage: Boolean
    )

    data class CreateSeasonHouseCommand(
        val name: String,
        val dailyCapacity: Int = 12,
        val capacityLimited: Boolean = true,
        val displayLabel: String? = null,
        val badgeColor: SeasonHouseBadgeColor? = null
    )

    data class UpdateHousePolicyCommand(
        val expectedVersion: Long? = null,
        val name: String? = null,
        val active: Boolean? = null,
        val dailyCapacity: Int? = null,
        val capacityLimited: Boolean? = null,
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
        val guestDailyCapacity: Int? = null,
        val clearGuestDailyCapacity: Boolean = false
    )

    data class UpdateHouseCrewLinkCommand(
        val expectedVersion: Long? = null,
        val guaranteedCapacity: Int? = null,
        val displayLabel: String? = null,
        val clearDisplayLabel: Boolean = false,
        val badgeColor: SeasonHouseBadgeColor? = null,
        val teachingEnabled: Boolean? = null,
        val guestEnabled: Boolean? = null,
        val guestApprovalMode: GuestApprovalMode? = null,
        val guestPerNightFeeKrw: Int? = null,
        val paygPerNightFeeKrw: Int? = null
    )

    data class ConnectedCrewView(
        val linkId: Long,
        val crewId: Long,
        val crewCode: String,
        val crewName: String,
        val displayLabel: String?,
        val effectiveShortName: String,
        val badgeColor: SeasonHouseBadgeColor,
        val role: SeasonHouseCrewRole,
        val guaranteedCapacity: Int,
        val teachingEnabled: Boolean?,
        val guestEnabled: Boolean?,
        val guestApprovalMode: GuestApprovalMode?,
        val guestPerNightFeeKrw: Int?,
        val joinedAt: LocalDateTime,
        val paygPerNightFeeKrw: Int? = null
    )

    data class SeasonHouseDetailView(
        val seasonHouseId: Long,
        val publicCode: String,
        val name: String,
        val active: Boolean,
        val shared: Boolean,
        val version: Long,
        val canManage: Boolean,
        val myCrewId: Long?,
        val myCrewRole: SeasonHouseCrewRole?,
        val dailyCapacity: Int,
        val capacityLimited: Boolean,
        val totalGuaranteedCapacity: Int,
        val sharedPoolCapacity: Int,
        val openDayOfWeek: DayOfWeek?,
        val openTimeKst: LocalTime?,
        val openOffsetDays: Int,
        val bookingWindowDays: Int,
        val cancelCutoffMode: CancelCutoffMode = CancelCutoffMode.STAY_DATE,
        val cancelCutoffDayOfWeek: DayOfWeek = DayOfWeek.FRIDAY,
        val cancelCutoffDayOffset: Int,
        val cancelCutoffTimeKst: LocalTime,
        val guestDailyCapacity: Int?,
        val crews: List<ConnectedCrewView>,
        val lateApplicationEnabled: Boolean = false,
        val lateApplicationApprovalMode: LateApplicationApprovalMode = LateApplicationApprovalMode.AUTO_APPROVE,
        val lateApplicationSameDayBlocked: Boolean = false
    )
}
