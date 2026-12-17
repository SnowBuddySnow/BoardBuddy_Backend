package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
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
class CrewInvitationService(
    private val invitations: CrewInvitationRepository,
    private val redemptions: CrewInvitationRedemptionRepository,
    private val crews: CoreCrewRepository,
    private val accounts: AccountRepository,
    private val memberships: CrewMembershipRepository,
    private val applications: MembershipApplicationRepository,
    private val clock: Clock,
    private val initialPasses: InitialSeasonPassService
) {
    @Value("\${boardbuddy.features.crew-school-verification-enforced:false}")
    private var schoolVerificationEnforced = false
    private val random = SecureRandom()

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(accountId: Long, crewId: Long, hours: Int, maxUses: Int): Created {
        require(hours in 1..336 && maxUses in 1..500) { "Invitation lifetime or use limit is invalid" }
        val crew = managedCrew(accountId, crewId)
        val now = LocalDateTime.now(clock)
        require(invitations.countByCrewIdAndRevokedAtIsNullAndExpiresAtAfter(crewId, now) < 20) { "Revoke an existing invitation before creating more" }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val invitation = invitations.save(CrewInvitation(crew = crew, createdBy = accounts.getReferenceById(accountId),
            tokenHash = hash(token), expiresAt = now.plusHours(hours.toLong()), maxUses = maxUses, createdAt = now))
        return Created(InvitationView.from(invitation), token)
    }

    @Transactional(readOnly = true)
    fun preview(token: String): Preview {
        val invitation = byToken(token)
        requireAvailable(invitation)
        if (invitation.useCount >= invitation.maxUses) unavailable()
        return Preview(
            crewName = invitation.crew.name,
            schoolName = invitation.crew.affiliatedSchool?.name,
            expiresAt = invitation.expiresAt,
            approvalRequired = !invitation.crew.inviteLinkAutoJoinEnabled
        )
    }

    @Transactional(readOnly = true)
    fun list(accountId: Long, crewId: Long): List<InvitationView> {
        managedCrew(accountId, crewId, lock = false)
        return invitations.findAllByCrewIdOrderByCreatedAtDesc(crewId, PageRequest.of(0, 50)).map(InvitationView::from)
    }

    @Transactional
    fun revoke(accountId: Long, crewId: Long, invitationId: String) {
        managedCrew(accountId, crewId)
        val invitation = invitations.findForUpdate(invitationId).filter { it.crew.id == crewId }.orElseThrow { ResourceNotFoundException("Invitation not found") }
        if (invitation.revokedAt == null) invitation.revokedAt = LocalDateTime.now(clock)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun accept(accountId: Long, token: String): Receipt {
        // All join paths serialize on the applicant, then crew, then invitation. Never trust role or school from a link.
        val account = accounts.findForCrewJoin(accountId).orElseThrow { ForbiddenException("An active account is required") }
        if (!account.isActive()) throw ForbiddenException("Complete your profile before applying")
        if (!token.matches(Regex("[A-Za-z0-9_-]{43}"))) unavailable()
        // A scalar projection avoids loading a stale invitation before acquiring its lock.
        val candidate = invitations.referenceForHash(hash(token)).orElseThrow { unavailable() }
        val crew = crews.findForInvitation(candidate.crewId).orElseThrow { unavailable() }
        val invitation = invitations.findForUpdate(candidate.id).orElseThrow { unavailable() }
        requireAvailable(invitation)
        val activeMembership = memberships.findForCrewJoin(account, CrewMembershipStatus.ACTIVE).orElse(null)
        if (activeMembership != null) {
            if (activeMembership.crew.id != crew.id) throw ForbiddenException("Account already belongs to another crew")
            return Receipt(crew.id!!, "JOINED")
        }
        val autoJoin = crew.inviteLinkAutoJoinEnabled
        if (!autoJoin && schoolVerificationEnforced && !crew.verifiedSchoolAutoJoinEnabled && crew.isSchoolVerificationRequired() &&
            account.universityVerificationStatus != UniversityVerificationStatus.VERIFIED) {
            throw ForbiddenException("School verification is required to join this crew")
        }
        val previous = redemptions.findByInvitationIdAndAccountId(invitation.id, accountId).orElse(null)
        if (previous != null) {
            if (previous.application.status != MembershipApplicationStatus.PENDING) throw IllegalStateException("This invitation application has already been processed")
            return Receipt(crew.id!!, "PENDING")
        }
        if (invitation.useCount >= invitation.maxUses) unavailable()
        val now = LocalDateTime.now(clock)
        val application = applications.findAllByAccountAndCrewAndStatus(account, crew, MembershipApplicationStatus.PENDING).firstOrNull()
            ?: MembershipApplication(account = account, crew = crew, status = MembershipApplicationStatus.PENDING)
        application.requiresOperatorApproval = !autoJoin
        if (autoJoin) {
            application.approveAutomatically(now)
            val joinedMembership = CrewMembership(
                account = account,
                crew = crew,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = now
            )
            memberships.save(joinedMembership)
            initialPasses.assign(joinedMembership, accountId)
        }
        redemptions.save(CrewInvitationRedemption(invitation = invitation, account = account, application = applications.save(application), createdAt = now))
        invitation.useCount += 1
        return Receipt(crew.id!!, if (autoJoin) "JOINED" else "PENDING")
    }

    private fun managedCrew(accountId: Long, crewId: Long, lock: Boolean = true): CoreCrew {
        val account = accounts.findById(accountId).filter(Account::isActive).orElseThrow { ForbiddenException("An active account is required") }
        val crew = (if (lock) crews.findForInvitation(crewId) else crews.findById(crewId)).orElseThrow { ResourceNotFoundException("Crew not found") }
        val member = memberships.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE).orElse(null)
        if (member == null || !member.hasManagerAccess()) throw ForbiddenException("Active crew manager access is required")
        if (!crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED) throw ForbiddenException("Crew approval is required")
        return crew
    }
    private fun byToken(token: String): CrewInvitation {
        if (!token.matches(Regex("[A-Za-z0-9_-]{43}"))) unavailable()
        return invitations.findByTokenHash(hash(token)).orElseThrow { unavailable() }
    }
    private fun requireAvailable(invitation: CrewInvitation) {
        if (invitation.revokedAt != null || !invitation.expiresAt.isAfter(LocalDateTime.now(clock)) || !invitation.crew.isActive() || invitation.crew.approvalStatus != CrewApprovalStatus.APPROVED) unavailable()
        if (!invitation.createdBy.isActive() || memberships.findByAccountAndCrewAndStatus(invitation.createdBy, invitation.crew, CrewMembershipStatus.ACTIVE).orElse(null)?.hasManagerAccess() != true) unavailable()
    }
    private fun unavailable(): Nothing = throw ResourceNotFoundException("Invitation is unavailable")
    private fun hash(token: String): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

    data class Preview(val crewName: String, val schoolName: String?, val expiresAt: LocalDateTime, val approvalRequired: Boolean)
    data class Created(val invitation: InvitationView, val token: String)
    data class Receipt(val crewId: Long, val status: String)
    data class InvitationView(val id: String, val expiresAt: LocalDateTime, val maxUses: Int, val useCount: Int, val revokedAt: LocalDateTime?, val createdAt: LocalDateTime) {
        companion object { fun from(value: CrewInvitation) = InvitationView(value.id, value.expiresAt, value.maxUses, value.useCount, value.revokedAt, value.createdAt) }
    }
}
