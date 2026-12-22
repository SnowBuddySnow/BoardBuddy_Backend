package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.account.application.InvalidPhoneVerificationCodeException
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.common.config.FeatureAvailabilityProperties
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitation
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitationTargetType
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.GuestInvitationRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

@Service
class SeasonGuestAccessService(
    private val invitations: GuestInvitationRepository,
    private val guests: ReservationGuestRepository,
    private val memberships: CrewMembershipRepository,
    private val challenges: PhoneVerificationChallengeRepository,
    private val phones: PhoneVerificationService,
    private val sender: PhoneVerificationSender,
    private val houses: SeasonHouseService,
    private val features: FeatureAvailabilityProperties,
    private val flags: FeatureFlags,
    private val clock: Clock,
    private val entities: EntityManager,
    transactionManager: PlatformTransactionManager
) {
    private val random = SecureRandom()
    private val transaction = TransactionTemplate(transactionManager).apply {
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }

    @Transactional(readOnly = true)
    fun preview(token: String): Preview {
        val invitation = link(token)
        if (invitation.targetType == GuestInvitationTargetType.EVENT) {
            check(invitation.usedAt == null) { "이미 사용된 초대 링크입니다." }
            return Preview("EVENT", null, null, invitation.expiresAt)
        }
        requireSeason(invitation)
        val link = houses.requireActiveLinkForCrew(invitation.crew!!.id!!)
        // Crews sharing the house see the guest's name on its calendar, so the consent names them too.
        val partners = houses.activeLinksForHouse(link.seasonHouse.id!!)
            .filter { it.crew.id != invitation.crew!!.id }.map { it.crew.name }
        return Preview("SEASON", invitation.crew!!.name, link.guestPerNightFeeKrw, invitation.expiresAt, partners)
    }

    fun start(token: String, phoneNumber: String): PhoneVerificationService.ChallengeStarted {
        val prepared = checkNotNull(transaction.execute {
            val invitation = link(token, lock = true)
            requireSeason(invitation)
            val phone = PhoneVerificationService.normalizeKoreanMobile(phoneNumber)
            check(invitation.verifiedGuest == null || invitation.verifiedGuest!!.normalizedPhoneNumber == phone) {
                "이미 사용된 초대 링크입니다. 초대한 부원에게 새 링크를 요청해 주세요."
            }
            // The link lock serializes retries, and failed/ambiguous SMS sends still spend quota.
            check(challenges.countByGuestInvitationIdAndCreatedAtAfter(invitation.id, now().minusDays(1)) < 20) {
                "초대 링크의 인증 요청 한도를 초과했습니다. 나중에 다시 시도해 주세요."
            }
            phones.prepareGuestVerification(phone, invitation.id)
        })
        sender.sendVerificationCode(prepared.phoneNumber, prepared.code)
        return prepared.challenge
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun confirm(token: String, challengeId: String, code: String, name: String, privacyConsent: Boolean,
        privacyVersion: Int = 1, thirdPartyConsent: Boolean = false): Verified {
        require(privacyConsent) { "게스트 예약을 위한 개인정보 수집·이용에 동의해 주세요." }
        require(privacyVersion in PRIVACY_VERSIONS) { "개인정보 동의 내용이 바뀌었어요. 화면을 새로고침해 주세요." }
        require(privacyVersion < SEPARATE_PROVISION_VERSION || thirdPartyConsent) { "시즌방 운영진에게 개인정보를 제공하는 데 동의해 주세요." }
        require(name.trim().isNotEmpty() && name.trim().length <= 50) { "이름을 확인해 주세요." }
        val invitation = link(token, lock = true)
        requireSeason(invitation)
        val challenge = challenges.findById(challengeId).orElseThrow { ForbiddenException("본인 인증이 필요합니다.") }
        if (challenge.guestInvitationId != invitation.id) throw ForbiddenException("초대 링크에 대한 본인 인증이 필요합니다.")
        val verified = phones.confirmGuestVerification(challengeId, code)
        val boundGuest = invitation.verifiedGuest
        if (boundGuest != null && boundGuest.normalizedPhoneNumber != verified.normalizedPhoneNumber) {
            throw ForbiddenException("이 초대 링크를 사용할 수 없습니다.")
        }
        val guest = boundGuest ?: run {
            guests.insertIfAbsent(PublicCodeEntity.generatePublicCode("GU"), name.trim(),
                verified.normalizedPhoneNumber, verified.verifiedAt)
            // Read by phone, never by generated code: an unrelated code collision must fail closed.
            guests.findByNormalizedPhoneNumber(verified.normalizedPhoneNumber).orElseThrow()
        }
        guest.phoneVerifiedAt = maxOf(guest.phoneVerifiedAt, verified.verifiedAt)
        invitation.verifiedGuest = guest
        invitation.usedAt = invitation.usedAt ?: now()
        invitation.privacyVersion = privacyVersion
        invitation.privacyAgreedAt = now()
        val proof = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        invitation.bookingTokenHash = digest(proof)
        invitation.bookingTokenExpiresAt = minOf(now().plusMinutes(30), invitation.expiresAt)
        return Verified(proof, guest.name, invitation.bookingTokenExpiresAt!!)
    }

    @Transactional(readOnly = true)
    fun scope(token: String): Scope {
        val invitation = session(token)
        return Scope(invitation.id, invitation.createdBy.id!!, invitation.crew!!.id!!, invitation.verifiedGuest!!.id!!)
    }
    data class Scope(val invitationId: String, val sponsorId: Long, val crewId: Long, val guestId: Long)

    /** Called again under the booking transaction so revocation cannot race a write. */
    fun session(token: String, lock: Boolean = false): GuestInvitation {
        if (!TOKEN.matches(token)) throw invalidSession()
        val invitation = (if (lock) invitations.findForUpdateByBookingTokenHash(digest(token))
            else invitations.findByBookingTokenHash(digest(token))).orElseThrow(::invalidSession)
        // OpenEntityManagerInView may already hold the scope read. Reload under the row lock
        // so every date sees proof expiry/revocation committed since the previous date.
        if (lock) entities.refresh(invitation)
        if (invitation.verifiedGuest == null || invitation.bookingTokenExpiresAt?.isAfter(now()) != true) throw invalidSession()
        requireSeason(invitation)
        return invitation
    }

    private fun link(token: String, lock: Boolean = false): GuestInvitation {
        if (!TOKEN.matches(token)) throw unavailable()
        val invitation = (if (lock) invitations.findForUpdateByTokenHash(digest(token))
            else invitations.findByTokenHash(digest(token))).orElseThrow(::unavailable)
        if (invitation.revokedAt != null || !invitation.expiresAt.isAfter(now()) ||
            (invitation.usedAt != null && invitation.verifiedGuest == null)) throw unavailable()
        return invitation
    }

    private fun requireSeason(invitation: GuestInvitation) {
        flags.requireEnabled(ReleaseFlags.SEASON_GUEST_SELF_BOOKING)
        if (!features.seasonHouseReservationsEnabled || invitation.targetType != GuestInvitationTargetType.SEASON ||
            invitation.revokedAt != null || !invitation.expiresAt.isAfter(now())) throw unavailable()
        val crew = invitation.crew ?: throw unavailable()
        if (!crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED || !crew.seasonHouseActive || !crew.seasonHouseGuestEnabled ||
            !invitation.createdBy.isActive() ||
            !memberships.existsByAccountAndCrewAndStatus(invitation.createdBy, crew, CrewMembershipStatus.ACTIVE)) throw unavailable()
        val house = houses.requireActiveLinkForCrew(crew.id!!)
        if (!house.guestEnabled || !house.seasonHouse.active) throw unavailable()
    }

    private fun now() = LocalDateTime.now(clock)
    private fun unavailable() = ResourceNotFoundException("게스트 초대 링크가 만료·회수되었거나 현재 예약할 수 없습니다.")
    private fun invalidSession() = ForbiddenException("인증 시간이 만료되었습니다. 초대 링크에서 다시 본인 인증해 주세요.")
    private fun digest(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
    data class Preview(val targetType: String, val crewName: String?, val perNightFeeKrw: Int?, val expiresAt: LocalDateTime,
        val partnerCrewNames: List<String> = emptyList())
    data class Verified(val bookingToken: String, val name: String, val expiresAt: LocalDateTime)
    companion object {
        private val TOKEN = Regex("[A-Za-z0-9_-]{43}")

        /** 1 = one checkbox for everything; 2 = collection and use, and provision to the crews, agreed separately. */
        const val SEPARATE_PROVISION_VERSION = 2
        val PRIVACY_VERSIONS = 1..SEPARATE_PROVISION_VERSION
    }
}
