package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInviteLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

@Service
class OrganizerGroupInviteLinkService(
    private val clock: Clock,
    private val accountRepository: AccountRepository,
    private val crewMembershipRepository: CrewMembershipRepository,
    private val eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository,
    private val membershipRepository: EventOrganizerGroupMembershipRepository,
    private val groupCrewRepository: EventOrganizerGroupCrewRepository,
    private val inviteLinkRepository: EventOrganizerGroupInviteLinkRepository,
    private val organizerGroupService: OrganizerGroupService
) {

    private val secureRandom = SecureRandom()

    companion object {
        private const val TOKEN_BYTES = 32
        private const val MAX_EXPIRY_HOURS = 24 * 30
        private const val MAX_USES = 100
    }

    @Transactional
    fun create(
        accountId: Long,
        groupId: Long,
        proposedRole: EventOrganizerGroupRole?,
        eligibilityPolicy: OrganizerInviteEligibilityPolicy?,
        expiresInHours: Int,
        maxUses: Int?
    ): CreatedInviteLink {
        val creator = requireAccount(accountId)
        val group = organizerGroupService.requireInviteLinkManagement(accountId, groupId)
        validateConfiguration(proposedRole, eligibilityPolicy, expiresInHours, maxUses)

        val rawToken = generateToken()
        val link = inviteLinkRepository.save(
            EventOrganizerGroupInviteLink(
                eventOrganizerGroup = group,
                createdByAccount = creator,
                proposedRole = proposedRole!!,
                eligibilityPolicy = eligibilityPolicy!!,
                tokenHash = sha256(rawToken),
                expiresAt = now().plusHours(expiresInHours.toLong()),
                maxUses = maxUses
            )
        )
        return CreatedInviteLink(link, rawToken)
    }

    @Transactional(readOnly = true)
    fun list(accountId: Long, groupId: Long): List<EventOrganizerGroupInviteLink> {
        organizerGroupService.requireInviteLinkManagement(accountId, groupId)
        return inviteLinkRepository.findByEventOrganizerGroupIdOrderByCreatedAtDesc(groupId)
    }

    @Transactional
    fun revoke(accountId: Long, groupId: Long, inviteLinkId: Long) {
        organizerGroupService.requireInviteLinkManagement(accountId, groupId)
        val link = inviteLinkRepository.findById(inviteLinkId)
            .filter { item -> item.eventOrganizerGroup.id == groupId }
            .orElseThrow { ResourceNotFoundException("Invitation link not found") }
        link.revoke(now())
        inviteLinkRepository.save(link)
    }

    @Transactional(readOnly = true)
    fun preview(accountId: Long, rawToken: String): InviteLinkPreview {
        val account = requireAccount(accountId)
        val link = inviteLinkRepository.findByTokenHash(sha256(rawToken))
            .orElseThrow { ResourceNotFoundException("Invitation link not found") }
        val eligibility = evaluateEligibility(account, link, now())
        return InviteLinkPreview(link, eligibility.eligible, eligibility.reason)
    }

    @Transactional
    fun accept(accountId: Long, rawToken: String): EventOrganizerGroupMembership {
        val account = requireAccount(accountId)
        val link = inviteLinkRepository.findByTokenHashForUpdate(sha256(rawToken))
            .orElseThrow { ResourceNotFoundException("Invitation link not found") }
        val currentNow = now()
        val eligibility = evaluateEligibility(account, link, currentNow)
        if (!link.isAvailable(currentNow)) {
            throw IllegalStateException("Invitation link is expired, exhausted, or revoked")
        }
        if (!eligibility.eligible) {
            throw ForbiddenException(eligibility.reason)
        }

        val crewMembership = requireActiveCrewMembership(account)
        val membership = membershipRepository.save(
            EventOrganizerGroupMembership(
                eventOrganizerGroup = link.eventOrganizerGroup,
                account = account,
                crew = crewMembership.crew,
                role = link.proposedRole
            )
        )
        ensureGroupCrew(link.eventOrganizerGroup, crewMembership)
        link.recordUse(currentNow)
        inviteLinkRepository.save(link)
        return membership
    }

    fun statusOf(link: EventOrganizerGroupInviteLink): String {
        if (link.revokedAt != null) return "REVOKED"
        if (link.isExpired(now())) return "EXPIRED"
        if (link.isExhausted()) return "EXHAUSTED"
        return "ACTIVE"
    }

    private fun evaluateEligibility(
        account: Account,
        link: EventOrganizerGroupInviteLink,
        now: LocalDateTime
    ): Eligibility {
        if (!link.isAvailable(now)) {
            return Eligibility(false, "Invitation link is expired, exhausted, or revoked")
        }
        if (membershipRepository.existsByEventOrganizerGroupIdAndAccountId(
                link.eventOrganizerGroup.id!!, account.id!!
            )
        ) {
            return Eligibility(false, "You already belong to this organizer group")
        }

        val membership = crewMembershipRepository
            .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
            .orElse(null)
            ?: return Eligibility(false, "An active crew membership is required")

        if (!membership.crew.isActive()) {
            return Eligibility(false, "The crew is not active")
        }

        if (membership.role == CrewRole.CREW_CAPTAIN ||
            eventManagerAssignmentRepository.existsByCrewAndAccount(membership.crew, account)
        ) {
            return Eligibility(true, "Eligible as an assigned event manager")
        }
        val crewLeader = membership.hasManagerAccess()
        if (link.eligibilityPolicy == OrganizerInviteEligibilityPolicy.CREW_LEADERS_OR_EVENT_MANAGERS &&
            crewLeader
        ) {
            return Eligibility(true, "Eligible as a crew manager")
        }
        return Eligibility(
            false,
            if (link.eligibilityPolicy == OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY) {
                "This link requires an assigned event manager"
            } else {
                "This link requires a crew manager or assigned event manager"
            }
        )
    }

    private fun validateConfiguration(
        proposedRole: EventOrganizerGroupRole?,
        eligibilityPolicy: OrganizerInviteEligibilityPolicy?,
        expiresInHours: Int,
        maxUses: Int?
    ) {
        if (proposedRole == null || proposedRole == EventOrganizerGroupRole.EVENT_GROUP_OWNER) {
            throw IllegalArgumentException("Invitation links may grant manager or viewer only")
        }
        if (eligibilityPolicy == null) {
            throw IllegalArgumentException("Invitation eligibility policy is required")
        }
        if (expiresInHours < 1 || expiresInHours > MAX_EXPIRY_HOURS) {
            throw IllegalArgumentException("Invitation link expiry must be between 1 and 720 hours")
        }
        if (maxUses != null && (maxUses < 1 || maxUses > MAX_USES)) {
            throw IllegalArgumentException("Invitation link max uses must be between 1 and 100")
        }
    }

    private fun ensureGroupCrew(group: EventOrganizerGroup, crewMembership: CrewMembership) {
        if (!groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(
                group.id!!, crewMembership.crew.id!!
            )
        ) {
            groupCrewRepository.save(
                EventOrganizerGroupCrew(
                    eventOrganizerGroup = group,
                    crew = crewMembership.crew
                )
            )
        }
    }

    private fun requireActiveCrewMembership(account: Account): CrewMembership {
        return crewMembershipRepository.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
            .orElseThrow { ForbiddenException("An active crew membership is required") }
    }

    private fun requireAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
    }

    private fun now(): LocalDateTime {
        return LocalDateTime.now(clock)
    }

    private fun generateToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256(rawToken: String?): String {
        if (rawToken == null || rawToken.length < 20 || rawToken.length > 200) {
            throw ResourceNotFoundException("Invitation link not found")
        }
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            HexFormat.of().formatHex(
                digest.digest(rawToken.toByteArray(StandardCharsets.UTF_8))
            )
        } catch (exception: NoSuchAlgorithmException) {
            throw IllegalStateException("SHA-256 is unavailable", exception)
        }
    }

    data class CreatedInviteLink(val link: EventOrganizerGroupInviteLink, val rawToken: String)

    data class InviteLinkPreview(
        val link: EventOrganizerGroupInviteLink,
        val eligible: Boolean,
        val eligibilityReason: String
    )

    private data class Eligibility(val eligible: Boolean, val reason: String)
}
