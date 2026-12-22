package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.config.FeatureAvailabilityProperties
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.application.EventService
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitation
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitationTargetType
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.GuestInvitationRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

@Service
class GuestInvitationService(
    private val invitations: GuestInvitationRepository,
    private val crews: CoreCrewRepository,
    private val events: EventRepository,
    private val eventService: EventService,
    private val accounts: AccountRepository,
    private val memberships: CrewMembershipRepository,
    private val features: FeatureAvailabilityProperties,
    private val flags: FeatureFlags,
    private val clock: Clock
) {
    private val random = SecureRandom()

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(
        accountId: Long,
        targetType: GuestInvitationTargetType,
        crewId: Long?,
        eventId: Long?,
        expiresInHours: Int
    ): Created {
        require(expiresInHours in 1..168) { "초대 유효 시간은 1~168시간 사이여야 합니다." }
        val account = requireActiveAccount(accountId)
        val now = LocalDateTime.now(clock)
        require(invitations.countByCreatedByIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(accountId, now) < MAX_ACTIVE_PER_MEMBER) {
            "사용하지 않은 게스트 초대 링크가 너무 많습니다. 기존 링크를 회수한 뒤 다시 만들어 주세요."
        }

        val (crew, event) = when (targetType) {
            GuestInvitationTargetType.SEASON -> {
                val targetCrewId = crewId ?: throw IllegalArgumentException("crewId is required for SEASON guest invitation")
                require(eventId == null) { "eventId must not be set for SEASON guest invitation" }
                requireSeasonAvailable()
                val targetCrew = requireActiveMemberCrew(account, targetCrewId)
                targetCrew to null
            }
            GuestInvitationTargetType.EVENT -> {
                val targetEventId = eventId ?: throw IllegalArgumentException("eventId is required for EVENT guest invitation")
                require(crewId == null) { "crewId must not be set for EVENT guest invitation" }
                val targetEvent = requireAvailableEvent(targetEventId)
                requireEventManager(account, targetEvent)
                null to targetEvent
            }
        }

        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val saved = invitations.save(
            GuestInvitation(
                targetType = targetType,
                crew = crew,
                event = event,
                createdBy = account,
                tokenHash = hash(token),
                expiresAt = now.plusHours(expiresInHours.toLong()),
                createdAt = now
            )
        )
        return Created(InvitationView.from(saved, now), token)
    }

    @Transactional(readOnly = true)
    fun listMine(
        accountId: Long,
        targetType: GuestInvitationTargetType,
        crewId: Long?,
        eventId: Long?
    ): List<InvitationView> {
        val account = requireActiveAccount(accountId)
        val now = LocalDateTime.now(clock)
        val recent = PageRequest.of(0, RECENT_HISTORY)
        val open = PageRequest.of(0, MAX_OPEN_LISTED)
        // Every link that can still be revoked (for SEASON that includes used ones, see revoke), plus the
        // latest history: newer revoked or finished links must not push an older live one off the list.
        val rows = when (targetType) {
            GuestInvitationTargetType.SEASON -> {
                val targetCrewId = crewId ?: throw IllegalArgumentException("crewId is required")
                requireActiveMemberCrew(account, targetCrewId, requireSeasonActive = false)
                invitations.findOpenForCrew(accountId, targetType, targetCrewId, now, open) +
                    invitations.findAllByCreatedByIdAndTargetTypeAndCrewIdOrderByCreatedAtDesc(accountId, targetType, targetCrewId, recent)
            }
            GuestInvitationTargetType.EVENT -> {
                val targetEventId = eventId ?: throw IllegalArgumentException("eventId is required")
                events.findById(targetEventId).orElseThrow { ResourceNotFoundException("Event not found") }
                invitations.findOpenForEvent(accountId, targetType, targetEventId, now, open) +
                    invitations.findAllByCreatedByIdAndTargetTypeAndEventIdOrderByCreatedAtDesc(accountId, targetType, targetEventId, recent)
            }
        }.distinctBy { it.id }.sortedByDescending { it.createdAt }
        return rows.map { InvitationView.from(it, now) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun revoke(accountId: Long, invitationId: String) {
        val account = requireActiveAccount(accountId)
        val invitation = invitations.findForUpdate(invitationId)
            .orElseThrow { ResourceNotFoundException("Guest invitation not found") }
        val isCreator = invitation.createdBy.id == accountId
        val isCrewManager = invitation.crew?.let { crew ->
            memberships.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
                .map { it.hasManagerAccess() }
                .orElse(false)
        } ?: false
        if (!isCreator && !isCrewManager && !account.isPlatformAdmin &&
            invitation.event?.let { eventService.canEditEvent(account, it) } != true
        ) {
            throw ForbiddenException("이 게스트 초대 링크를 회수할 권한이 없습니다.")
        }
        if ((invitation.usedAt == null || invitation.targetType == GuestInvitationTargetType.SEASON) && invitation.revokedAt == null) {
            invitation.revokedAt = LocalDateTime.now(clock)
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun redeem(accountId: Long, token: String): Redeemed {
        val account = requireActiveAccount(accountId)
        if (!token.matches(TOKEN_REGEX)) {
            throw ResourceNotFoundException("게스트 초대 링크가 유효하지 않습니다.")
        }
        val invitation = invitations.findForUpdateByTokenHash(hash(token))
            .orElseThrow { ResourceNotFoundException("게스트 초대 링크가 유효하지 않습니다.") }
        val now = LocalDateTime.now(clock)

        if (invitation.usedAt != null) {
            throw IllegalStateException("이미 사용된 게스트 초대 링크입니다. 초대한 부원에게 새 링크를 요청해 주세요.")
        }
        if (invitation.revokedAt != null || !invitation.expiresAt.isAfter(now)) {
            throw ResourceNotFoundException("게스트 초대 링크가 만료되었거나 회수되었습니다.")
        }

        when (invitation.targetType) {
            GuestInvitationTargetType.SEASON -> {
                requireSeasonAvailable()
                val crew = invitation.crew ?: throw ResourceNotFoundException("Crew not found")
                if (!crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED || !crew.seasonHouseActive) {
                    throw IllegalStateException("현재 이 크루의 시즌방 게스트 예약을 이용할 수 없습니다.")
                }
                if (!crew.seasonHouseGuestEnabled) {
                    throw IllegalStateException("시즌방 게스트 예약이 비활성화된 크루입니다.")
                }
                if (flags.isEnabled(ReleaseFlags.SEASON_GUEST_SELF_BOOKING)) {
                    throw ForbiddenException("시즌방 게스트는 초대 링크에서 본인 인증 후 직접 예약해 주세요.")
                }
                val activeMember = memberships.existsByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
                if (!activeMember) {
                    throw ForbiddenException("시즌방 게스트 예약은 해당 크루의 부원이 대신 접수할 수 있어요. 크루 운영진이나 초대한 부원에게 요청해 주세요.")
                }
            }
            GuestInvitationTargetType.EVENT -> {
                val event = invitation.event ?: throw ResourceNotFoundException("Event not found")
                // Invitations issued before a role change must not outlive the issuer's authority.
                requireEventManager(invitation.createdBy, event)
                if (event.status != EventStatus.OPEN) {
                    throw IllegalStateException("현재 참여할 수 없는 이벤트입니다.")
                }
            }
        }

        invitation.usedAt = now
        invitation.usedBy = account

        return Redeemed(
            invitationId = invitation.id,
            targetType = invitation.targetType,
            crewId = invitation.crew?.id,
            eventId = invitation.event?.id
        )
    }

    private fun requireActiveAccount(accountId: Long): Account {
        return accounts.findById(accountId)
            .filter(Account::isActive)
            .orElseThrow { ForbiddenException("활성 계정이 필요합니다.") }
    }

    private fun requireSeasonAvailable() {
        if (!features.seasonHouseReservationsEnabled) {
            throw IllegalStateException("현재는 오프시즌 운영 중이라 시즌방 게스트 예약을 이용할 수 없습니다.")
        }
    }

    private fun requireActiveMemberCrew(account: Account, crewId: Long, requireSeasonActive: Boolean = true): CoreCrew {
        val crew = crews.findById(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED) {
            throw ForbiddenException("승인된 활성 크루에서만 게스트 초대 링크를 만들 수 있습니다.")
        }
        if (requireSeasonActive && !crew.seasonHouseActive) {
            throw IllegalStateException("시즌방이 활성화된 크루에서만 시즌방 게스트 초대 링크를 만들 수 있습니다.")
        }
        if (requireSeasonActive && !crew.seasonHouseGuestEnabled) {
            throw IllegalStateException("시즌방 게스트 예약이 비활성화된 크루입니다.")
        }
        val activeMember = memberships.existsByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
        if (!activeMember) {
            throw ForbiddenException("해당 크루의 부원만 시즌방 게스트 초대 링크를 만들 수 있습니다.")
        }
        return crew
    }

    private fun requireEventManager(account: Account, event: Event) {
        if (!account.isActive() || !eventService.canEditEvent(account, event)) {
            throw ForbiddenException("이벤트 운영진만 게스트를 초대할 수 있습니다.")
        }
    }

    private fun requireAvailableEvent(eventId: Long): Event {
        val event = events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        if (event.status != EventStatus.OPEN) {
            throw IllegalStateException("진행 중인 이벤트에서만 게스트 초대 링크를 만들 수 있습니다.")
        }
        return event
    }

    private fun hash(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

    companion object {
        private const val MAX_ACTIVE_PER_MEMBER = 20L
        private const val RECENT_HISTORY = 20
        private const val MAX_OPEN_LISTED = 200
        private val TOKEN_REGEX = Regex("[A-Za-z0-9_-]{43}")
    }

    data class Created(val invitation: InvitationView, val token: String)

    data class Redeemed(
        val invitationId: String,
        val targetType: GuestInvitationTargetType,
        val crewId: Long?,
        val eventId: Long?
    )

    data class InvitationView(
        val id: String,
        val targetType: GuestInvitationTargetType,
        val crewId: Long?,
        val eventId: Long?,
        val status: String,
        val expiresAt: LocalDateTime,
        val usedAt: LocalDateTime?,
        val revokedAt: LocalDateTime?,
        val createdAt: LocalDateTime
    ) {
        companion object {
            fun from(invitation: GuestInvitation, now: LocalDateTime): InvitationView {
                val status = when {
                    invitation.revokedAt != null -> "REVOKED"
                    invitation.usedAt != null -> "USED"
                    !invitation.expiresAt.isAfter(now) -> "EXPIRED"
                    else -> "AVAILABLE"
                }
                return InvitationView(
                    id = invitation.id,
                    targetType = invitation.targetType,
                    crewId = invitation.crew?.id,
                    eventId = invitation.event?.id,
                    status = status,
                    expiresAt = invitation.expiresAt,
                    usedAt = invitation.usedAt,
                    revokedAt = invitation.revokedAt,
                    createdAt = invitation.createdAt
                )
            }
        }
    }
}
