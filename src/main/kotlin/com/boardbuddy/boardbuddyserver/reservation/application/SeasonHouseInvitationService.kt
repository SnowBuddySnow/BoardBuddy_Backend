package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseBadgeColor
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseInvitation
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseInvitationRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseRepository
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

@Service
class SeasonHouseInvitationService(
    private val seasonHouseService: SeasonHouseService,
    private val seasonHouseRepository: SeasonHouseRepository,
    private val seasonHouseCrewRepository: SeasonHouseCrewRepository,
    private val invitationRepository: SeasonHouseInvitationRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val accountRepository: AccountRepository,
    private val bookingRepository: ReservationBookingRepository,
    private val auditRepository: ManagerActionLogRepository,
    private val clock: Clock
) {
    private val random = SecureRandom()

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(
        managerId: Long,
        seasonHouseId: Long,
        proposedGuaranteedCapacity: Int = 0,
        expiresInHours: Int = 72
    ): CreatedInvitation {
        require(expiresInHours in 1..168) { "초대 유효 시간은 1~168시간 사이여야 합니다." }
        require(proposedGuaranteedCapacity >= 0) { "제안 보장석은 0 이상이어야 합니다." }

        val ctx = seasonHouseService.requireHouseManager(managerId, seasonHouseId)
        val actingLink = ctx.actingLink
            ?: throw ForbiddenException("소속 크루 운영진만 초대 링크를 발급할 수 있습니다.")
        requireAvailableSource(ctx.house, actingLink.crew.id!!)
        val now = LocalDateTime.now(clock)
        val activeCount = invitationRepository.countBySeasonHouseIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(
            seasonHouseId,
            now
        )
        require(activeCount < MAX_ACTIVE_PER_HOUSE) {
            "사용하지 않은 시즌방 초대 링크가 너무 많습니다. 기존 링크를 회수한 뒤 다시 만들어 주세요."
        }

        val currentGuaranteed = ctx.links.sumOf { it.guaranteedCapacity }
        val remainingQuota = maxOf(0, ctx.house.dailyCapacity - currentGuaranteed)
        require(proposedGuaranteedCapacity <= remainingQuota) {
            "제안 보장석(${proposedGuaranteedCapacity}명)이 현재 배분 가능한 잔여 정원(${remainingQuota}명)을 초과합니다."
        }

        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val saved = invitationRepository.save(
            SeasonHouseInvitation(
                seasonHouse = ctx.house,
                createdBy = ctx.account,
                createdByCrew = actingLink.crew,
                tokenHash = hash(token),
                proposedGuaranteedCapacity = proposedGuaranteedCapacity,
                expiresAt = now.plusHours(expiresInHours.toLong()),
                createdAt = now
            )
        )
        auditRepository.save(
            ManagerActionLog(
                managerAccount = ctx.account,
                seasonHouseId = ctx.house.id,
                actionType = "SEASON_HOUSE_INVITATION_CREATED",
                reason = "house=${ctx.house.id} invite=${saved.id} proposedGuaranteed=$proposedGuaranteedCapacity"
            )
        )
        return CreatedInvitation(InvitationView.from(saved, now), token)
    }

    @Transactional(readOnly = true)
    fun list(managerId: Long, seasonHouseId: Long): List<InvitationView> {
        seasonHouseService.requireHouseManager(managerId, seasonHouseId)
        val now = LocalDateTime.now(clock)
        return invitationRepository
            .findAllBySeasonHouseIdOrderByCreatedAtDesc(seasonHouseId, PageRequest.of(0, 20))
            .map { InvitationView.from(it, now) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun revoke(managerId: Long, seasonHouseId: Long, invitationId: String) {
        val ctx = seasonHouseService.requireHouseManager(managerId, seasonHouseId)
        val invitation = invitationRepository.findForUpdate(invitationId)
            .orElseThrow { ResourceNotFoundException("시즌방 초대 링크를 찾을 수 없습니다.") }
        require(invitation.seasonHouse.id == seasonHouseId) { "해당 시즌방의 초대 링크가 아닙니다." }
        if (invitation.usedAt == null && invitation.revokedAt == null) {
            invitation.revokedAt = LocalDateTime.now(clock)
            auditRepository.save(
                ManagerActionLog(
                    managerAccount = ctx.account,
                    seasonHouseId = seasonHouseId,
                    actionType = "SEASON_HOUSE_INVITATION_REVOKED",
                    reason = "house=$seasonHouseId invite=$invitationId"
                )
            )
        }
    }

    @Transactional(readOnly = true)
    fun previewPublic(token: String): PublicPreviewView {
        if (!token.matches(TOKEN_REGEX)) {
            throw ResourceNotFoundException("시즌방 초대 링크가 유효하지 않습니다.")
        }
        val invitation = invitationRepository.findByTokenHash(hash(token))
            .orElseThrow { ResourceNotFoundException("시즌방 초대 링크가 유효하지 않습니다.") }
        val now = LocalDateTime.now(clock)
        validateUsable(invitation, now)
        requireAvailableSource(invitation.seasonHouse, invitation.createdByCrew.id!!)

        val house = invitation.seasonHouse
        val links = seasonHouseService.activeLinksForHouse(house.id!!)
        val totalGuaranteed = links.sumOf { it.guaranteedCapacity }
        val remainingQuota = maxOf(0, house.dailyCapacity - totalGuaranteed)

        return PublicPreviewView(
            seasonHouseName = house.name,
            dailyCapacity = house.dailyCapacity,
            capacityLimited = house.capacityLimited,
            proposedGuaranteedCapacity = minOf(invitation.proposedGuaranteedCapacity, remainingQuota),
            invitedByCrewName = invitation.createdByCrew.name,
            connectedCrewCount = links.size,
            expiresAt = invitation.expiresAt
        )
    }

    @Transactional(readOnly = true)
    fun preview(accountId: Long, token: String): PreviewView {
        val account = accountRepository.findById(accountId)
            .filter { it.isActive() }
            .orElseThrow { ForbiddenException("활성 계정이 필요합니다.") }
        if (!token.matches(TOKEN_REGEX)) {
            throw ResourceNotFoundException("시즌방 초대 링크가 유효하지 않습니다.")
        }
        val invitation = invitationRepository.findByTokenHash(hash(token))
            .orElseThrow { ResourceNotFoundException("시즌방 초대 링크가 유효하지 않습니다.") }
        val now = LocalDateTime.now(clock)
        validateUsable(invitation, now)
        requireAvailableSource(invitation.seasonHouse, invitation.createdByCrew.id!!)

        val house = invitation.seasonHouse
        val links = seasonHouseService.activeLinksForHouse(house.id!!)
        val membership = membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .firstOrNull()
        val isManager = membership?.hasManagerAccess() == true
        val callerCrew = membership?.crew
        val alreadyConnected = callerCrew?.id != null && links.any { it.crew.id == callerCrew.id }

        val existingLink = callerCrew?.id?.let { seasonHouseService.findActiveLinkForCrew(it) }
        val existingHouseShared = existingLink != null &&
            seasonHouseCrewRepository.countBySeasonHouseIdAndStatus(existingLink.seasonHouse.id!!, SeasonHouseCrewStatus.ACTIVE) > 1
        val existingUpcomingCount = if (existingLink != null && callerCrew?.id != null && !alreadyConnected) {
            bookingRepository.countUpcomingActiveBookingsForHouseAndCrew(
                existingLink.seasonHouse.id!!,
                callerCrew.id!!,
                LocalDate.now(clock)
            )
        } else 0L

        val totalGuaranteed = links.sumOf { it.guaranteedCapacity }
        val remainingQuota = maxOf(0, house.dailyCapacity - totalGuaranteed)

        return PreviewView(
            seasonHouseId = house.id!!,
            seasonHouseCode = house.publicCode ?: "",
            seasonHouseName = house.name,
            dailyCapacity = house.dailyCapacity,
            capacityLimited = house.capacityLimited,
            proposedGuaranteedCapacity = minOf(invitation.proposedGuaranteedCapacity, remainingQuota),
            invitedByCrewName = invitation.createdByCrew.name,
            expiresAt = invitation.expiresAt,
            connectedCrews = links.map {
                PreviewCrewSummary(
                    crewId = it.crew.id!!,
                    crewName = it.crew.name,
                    shortName = it.effectiveDisplayLabel(),
                    badgeColor = it.badgeColor,
                    guaranteedCapacity = it.guaranteedCapacity
                )
            },
            callerCrewId = callerCrew?.id,
            callerCrewName = callerCrew?.name,
            callerIsManager = isManager,
            alreadyConnected = alreadyConnected,
            hasExistingSeasonHouse = existingLink != null && !alreadyConnected,
            existingSeasonHouseName = if (!alreadyConnected) existingLink?.seasonHouse?.name else null,
            existingSeasonHouseShared = existingHouseShared && !alreadyConnected,
            existingUpcomingBookingCount = existingUpcomingCount
        )
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun accept(
        accountId: Long,
        token: String,
        displayLabel: String? = null,
        badgeColor: SeasonHouseBadgeColor? = null,
        replaceEmptyExisting: Boolean = false
    ): AcceptResult {
        val account = accountRepository.findById(accountId)
            .filter { it.isActive() }
            .orElseThrow { ForbiddenException("활성 계정이 필요합니다.") }
        if (!token.matches(TOKEN_REGEX)) {
            throw ResourceNotFoundException("시즌방 초대 링크가 유효하지 않습니다.")
        }
        val invitation = invitationRepository.findForUpdateByTokenHash(hash(token))
            .orElseThrow { ResourceNotFoundException("시즌방 초대 링크가 유효하지 않습니다.") }
        val now = LocalDateTime.now(clock)
        validateUsable(invitation, now)

        val membership = membershipRepository.findAllByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)
            .firstOrNull { it.hasManagerAccess() }
            ?: throw ForbiddenException("크루 운영진만 공동 시즌방 초대를 수락할 수 있습니다.")
        val joiningCrew = membership.crew
        if (!joiningCrew.isActive() || joiningCrew.approvalStatus != CrewApprovalStatus.APPROVED) {
            throw IllegalStateException("승인된 활성 크루만 공동 시즌방에 합류할 수 있습니다.")
        }

        val house = seasonHouseRepository.findForUpdate(invitation.seasonHouse.id!!)
            .orElseThrow { ResourceNotFoundException("시즌방을 찾을 수 없습니다.") }
        requireAvailableSource(house, invitation.createdByCrew.id!!)
        val existingHouseLinks = seasonHouseService.activeLinksForHouse(house.id!!)
        if (existingHouseLinks.any { it.crew.id == joiningCrew.id }) {
            throw SeasonHouseConflictException("이미 이 시즌방에 연결된 크루입니다.", code = "ALREADY_CONNECTED")
        }

        // Handle caller crew's existing active season house link. Booking holds this link lock, so take it
        // before counting upcoming bookings; a booking that committed first is then visible to the count.
        val currentLink = seasonHouseCrewRepository.lockActiveForCrewId(joiningCrew.id!!).orElse(null)
        if (currentLink != null) {
            val currentHouseId = currentLink.seasonHouse.id!!
            val currentHouseCrewCount = seasonHouseCrewRepository.countBySeasonHouseIdAndStatus(
                currentHouseId,
                SeasonHouseCrewStatus.ACTIVE
            )
            if (currentHouseCrewCount > 1) {
                throw SeasonHouseConflictException(
                    message = "현재 다른 공동 시즌방('${currentLink.seasonHouse.name}')에 연결되어 있습니다. 먼저 기존 시즌방 연결을 해제해 주세요.",
                    code = "CURRENTLY_IN_SHARED_HOUSE"
                )
            }
            val upcomingCount = bookingRepository.countUpcomingActiveBookingsForHouseAndCrew(
                currentHouseId,
                joiningCrew.id!!,
                LocalDate.now(clock)
            )
            if (upcomingCount > 0) {
                throw SeasonHouseConflictException(
                    message = "기존 시즌방에 예정된 숙박 예약이 ${upcomingCount}건 있어 바로 전환할 수 없습니다. 기존 예약을 정리한 뒤 다시 시도해 주세요.",
                    code = "EXISTING_HOUSE_HAS_UPCOMING_BOOKINGS",
                    details = mapOf("upcomingBookingCount" to upcomingCount)
                )
            }
            if (!replaceEmptyExisting) {
                throw SeasonHouseConflictException(
                    message = "기존 단독 시즌방('${currentLink.seasonHouse.name}')을 비활성화하고 공동 시즌방으로 전환할까요?",
                    code = "EXISTING_HOUSE_REPLACEMENT_REQUIRED",
                    details = mapOf("existingSeasonHouseName" to currentLink.seasonHouse.name)
                )
            }
            currentLink.leave(now)
            currentLink.seasonHouse.active = false
            seasonHouseCrewRepository.saveAndFlush(currentLink)
            seasonHouseRepository.saveAndFlush(currentLink.seasonHouse)
        }

        val totalGuaranteed = existingHouseLinks.sumOf { it.guaranteedCapacity }
        val remainingQuota = maxOf(0, house.dailyCapacity - totalGuaranteed)
        val appliedGuaranteed = minOf(invitation.proposedGuaranteedCapacity, remainingQuota)

        val usedColors = existingHouseLinks.map { it.badgeColor }.toSet()
        val chosenColor = badgeColor
            ?: SeasonHouseBadgeColor.entries.firstOrNull { it !in usedColors }
            ?: SeasonHouseBadgeColor.nextForIndex(existingHouseLinks.size)

        val normalizedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
        if (normalizedLabel != null) {
            require(normalizedLabel.length <= 12) { "캘린더 약칭은 최대 12자까지 입력할 수 있습니다." }
        }

        val newLink = try { seasonHouseCrewRepository.saveAndFlush(
            SeasonHouseCrew(
                seasonHouse = house,
                crew = joiningCrew,
                role = SeasonHouseCrewRole.CO_HOST,
                status = SeasonHouseCrewStatus.ACTIVE,
                guaranteedCapacity = appliedGuaranteed,
                displayLabel = normalizedLabel,
                badgeColor = chosenColor,
                joinedAt = now
            )
        )
        } catch (ex: org.springframework.dao.DataIntegrityViolationException) {
            if (generateSequence<Throwable>(ex) { it.cause }.any { it.message?.contains("uq_shc_active_crew", ignoreCase = true) == true }) {
                throw SeasonHouseConflictException("크루의 활성 시즌방 연결이 이미 변경되었습니다. 다시 확인해 주세요.", "ALREADY_CONNECTED")
            }
            throw ex
        }
        invitation.usedAt = now
        invitation.usedByAccount = account
        invitation.usedByCrew = joiningCrew
        invitationRepository.saveAndFlush(invitation)

        seasonHouseService.touchHouse(house, accountId, now)
        val savedHouse = seasonHouseRepository.saveAndFlush(house)

        auditRepository.save(
            ManagerActionLog(
                managerAccount = account,
                seasonHouseId = savedHouse.id,
                actionType = "SEASON_HOUSE_CREW_JOINED",
                reason = "house=${savedHouse.id} crew=${joiningCrew.id} invite=${invitation.id} guaranteed=$appliedGuaranteed"
            )
        )
        val updatedLinks = existingHouseLinks + newLink
        seasonHouseService.notifyPartnerCrewManagers(
            house = savedHouse,
            links = updatedLinks,
            actingCrewId = joiningCrew.id,
            actingAccount = account,
            type = "SEASON_HOUSE_CREW_JOINED",
            title = "공동 시즌방에 새 크루가 합류했어요",
            body = "'${joiningCrew.name}' 크루가 '${savedHouse.name}' 시즌방 공동 사용을 수락했습니다 (보장석 ${appliedGuaranteed}석)."
        )

        return AcceptResult(
            seasonHouse = seasonHouseService.toDetailView(savedHouse, updatedLinks, newLink, canManage = true, platformAdmin = account.isPlatformAdmin),
            appliedGuaranteedCapacity = appliedGuaranteed,
            quotaAdjusted = appliedGuaranteed < invitation.proposedGuaranteedCapacity
        )
    }

    private fun requireAvailableSource(house: com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse, crewId: Long) {
        if (!house.active) throw SeasonHouseConflictException("신규 이용이 중지된 시즌방의 초대입니다.", "HOUSE_INACTIVE")
        val source = seasonHouseCrewRepository.findBySeasonHouseIdAndCrewIdAndStatus(house.id!!, crewId, SeasonHouseCrewStatus.ACTIVE).orElse(null)
        if (source == null || !source.crew.isActive()) {
            throw SeasonHouseConflictException("초대한 크루의 시즌방 연결이 비활성화되었습니다.", "INVITATION_SOURCE_INACTIVE")
        }
    }

    private fun validateUsable(invitation: SeasonHouseInvitation, now: LocalDateTime) {
        if (invitation.usedAt != null) {
            throw SeasonHouseConflictException("이미 사용된 시즌방 초대 링크입니다.", code = "INVITATION_USED")
        }
        if (invitation.revokedAt != null) {
            throw SeasonHouseConflictException("회수된 시즌방 초대 링크입니다.", code = "INVITATION_REVOKED")
        }
        if (!invitation.expiresAt.isAfter(now)) {
            throw SeasonHouseConflictException("만료된 시즌방 초대 링크입니다.", code = "INVITATION_EXPIRED")
        }
    }

    private fun hash(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

    companion object {
        private const val MAX_ACTIVE_PER_HOUSE = 10L
        private val TOKEN_REGEX = Regex("[A-Za-z0-9_-]{43}")
    }

    data class CreatedInvitation(val invitation: InvitationView, val token: String)

    data class InvitationView(
        val id: String,
        val seasonHouseId: Long,
        val createdByCrewName: String,
        val proposedGuaranteedCapacity: Int,
        val status: String,
        val expiresAt: LocalDateTime,
        val usedAt: LocalDateTime?,
        val usedByCrewName: String?,
        val revokedAt: LocalDateTime?,
        val createdAt: LocalDateTime
    ) {
        companion object {
            fun from(invitation: SeasonHouseInvitation, now: LocalDateTime): InvitationView {
                val status = when {
                    invitation.usedAt != null -> "USED"
                    invitation.revokedAt != null -> "REVOKED"
                    !invitation.expiresAt.isAfter(now) -> "EXPIRED"
                    else -> "AVAILABLE"
                }
                return InvitationView(
                    id = invitation.id,
                    seasonHouseId = invitation.seasonHouse.id!!,
                    createdByCrewName = invitation.createdByCrew.name,
                    proposedGuaranteedCapacity = invitation.proposedGuaranteedCapacity,
                    status = status,
                    expiresAt = invitation.expiresAt,
                    usedAt = invitation.usedAt,
                    usedByCrewName = invitation.usedByCrew?.name,
                    revokedAt = invitation.revokedAt,
                    createdAt = invitation.createdAt
                )
            }
        }
    }

    data class PublicPreviewView(
        val seasonHouseName: String,
        val dailyCapacity: Int,
        val capacityLimited: Boolean,
        val proposedGuaranteedCapacity: Int,
        val invitedByCrewName: String,
        val connectedCrewCount: Int,
        val expiresAt: LocalDateTime
    )

    data class PreviewCrewSummary(
        val crewId: Long,
        val crewName: String,
        val shortName: String,
        val badgeColor: SeasonHouseBadgeColor,
        val guaranteedCapacity: Int
    )

    data class PreviewView(
        val seasonHouseId: Long,
        val seasonHouseCode: String,
        val seasonHouseName: String,
        val dailyCapacity: Int,
        val capacityLimited: Boolean,
        val proposedGuaranteedCapacity: Int,
        val invitedByCrewName: String,
        val expiresAt: LocalDateTime,
        val connectedCrews: List<PreviewCrewSummary>,
        val callerCrewId: Long?,
        val callerCrewName: String?,
        val callerIsManager: Boolean,
        val alreadyConnected: Boolean,
        val hasExistingSeasonHouse: Boolean,
        val existingSeasonHouseName: String?,
        val existingSeasonHouseShared: Boolean,
        val existingUpcomingBookingCount: Long
    )

    data class AcceptResult(
        val seasonHouse: SeasonHouseService.SeasonHouseDetailView,
        val appliedGuaranteedCapacity: Int,
        val quotaAdjusted: Boolean
    )
}
