package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountConsentRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.AttendanceRecordRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInviteLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentDraftRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.RestrictionRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.StrikeRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationReceiptRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

@Service
class PersonalDataExportService(
    private val accountRepository: AccountRepository,
    private val profileRepository: AccountProfileRepository,
    private val socialIdentityRepository: SocialIdentityRepository,
    private val phoneIdentityRepository: VerifiedPhoneIdentityRepository,
    private val phoneVerificationChallengeRepository: PhoneVerificationChallengeRepository,
    private val schoolEmailVerificationChallengeRepository: SchoolEmailVerificationChallengeRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val applicationRepository: MembershipApplicationRepository,
    private val crewEventManagerAssignmentRepository: CrewEventManagerAssignmentRepository,
    private val bookingRepository: ReservationBookingRepository,
    private val stayChargeRepository: StayChargeRepository,
    private val participantRepository: EventParticipantRepository,
    private val consentRepository: EventParticipantConsentRepository,
    private val consentDraftRepository: EventParticipantConsentDraftRepository,
    private val attendanceRepository: AttendanceRecordRepository,
    private val organizerMembershipRepository: EventOrganizerGroupMembershipRepository,
    private val organizerInvitationRepository: EventOrganizerGroupInvitationRepository,
    private val organizerInviteLinkRepository: EventOrganizerGroupInviteLinkRepository,
    private val restrictionRepository: RestrictionRepository,
    private val strikeRepository: StrikeRepository,
    private val managerActionLogRepository: ManagerActionLogRepository,
    private val notificationAccountTargetRepository: NotificationAccountTargetRepository,
    private val notificationReceiptRepository: NotificationReceiptRepository,
    private val clock: Clock,
    private val accountConsentRepository: AccountConsentRepository
) {

    @Transactional(readOnly = true)
    fun export(accountId: Long): PersonalDataExport {
        val account = accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val profile = profileRepository.findByAccount(account).orElse(null)
        val participants = participantRepository.findAllByAccountIdOrderByJoinedAtAsc(accountId)

        return PersonalDataExport(
            exportedAt = LocalDateTime.now(clock),
            account = AccountData(
                account.id,
                account.publicCode ?: "",
                account.status.name,
                account.userType.name,
                account.universityVerificationStatus.name,
                account.isPlatformAdmin,
                account.createdAt,
                account.updatedAt
            ),
            profile = profile?.let {
                ProfileData(
                    it.displayName,
                    it.email,
                    it.school?.publicCode,
                    it.school?.name,
                    it.studentNumber,
                    it.gender.name,
                    it.createdAt,
                    it.updatedAt
                )
            },
            socialIdentities = socialIdentityRepository.findAllByAccountId(accountId).map {
                SocialIdentityData(
                    it.provider.name,
                    it.providerUserId,
                    it.email,
                    it.profileImageUrl,
                    it.createdAt,
                    it.updatedAt
                )
            },
            verifiedPhone = phoneIdentityRepository.findByAccountId(accountId).map {
                VerifiedPhoneData(it.normalizedPhoneNumber, it.verifiedAt, it.createdAt, it.updatedAt)
            }.orElse(null),
            phoneVerificationHistory = phoneVerificationChallengeRepository
                .findAllByRequestedAccountIdOrderByCreatedAtAsc(accountId).map {
                    PhoneVerificationData(
                        it.normalizedPhoneNumber,
                        it.failedAttempts,
                        it.expiresAt,
                        it.verifiedAt,
                        it.consumedAt,
                        it.createdAt,
                        it.updatedAt
                    )
                },
            schoolEmailVerificationHistory = schoolEmailVerificationChallengeRepository
                .findAllByAccountIdOrderByCreatedAtAsc(accountId).map {
                    SchoolEmailVerificationData(
                        it.school.publicCode ?: "",
                        it.school.name,
                        it.email,
                        it.failedAttempts,
                        it.expiresAt,
                        it.verifiedAt,
                        it.consumedAt,
                        it.createdAt,
                        it.updatedAt
                    )
                },
            phoneSharingAlways = profile?.phoneSharingAlways == true,
            consentHistory = accountConsentRepository.findAllByAccountIdOrderByIdAsc(accountId).map {
                AccountConsentData(it.kind.name, it.agreed, it.documentVersion, it.recordedAt)
            },
            crewMemberships = membershipRepository.findAllByAccountIdOrderByCreatedAtAsc(accountId).map {
                CrewMembershipData(
                    it.crew.publicCode ?: "",
                    it.crew.name,
                    it.role.name,
                    it.managerAccess,
                    it.status.name,
                    it.joinedAt,
                    it.leftAt,
                    it.createdAt,
                    it.updatedAt
                )
            },
            crewApplications = applicationRepository.findAllByAccountOrderByCreatedAtDesc(account).map {
                CrewApplicationData(
                    it.publicCode ?: "",
                    it.crew.publicCode ?: "",
                    it.crew.name,
                    it.status.name,
                    it.processedAt,
                    it.createdAt,
                    it.updatedAt
                )
            },
            crewEventManagerAssignments = crewEventManagerAssignmentRepository.findByAccountId(accountId).map {
                CrewEventManagerAssignmentData(
                    it.crew.publicCode ?: "",
                    it.crew.name,
                    it.createdAt
                )
            },
            reservations = run {
                val personalBookings = bookingRepository.findAllPersonalBookings(accountId)
                val chargesByReservation = if (personalBookings.isEmpty()) {
                    emptyMap()
                } else {
                    stayChargeRepository.findAllByReservationIdIn(personalBookings.mapNotNull { it.id })
                        .associateBy { it.reservation?.id }
                }
                personalBookings.map {
                    ReservationData(
                        it.publicCode ?: "",
                        it.bookingCrew.publicCode ?: "",
                        it.bookingCrew.name,
                        it.reservationDay.reservationDate.toString(),
                        it.status.name,
                        chargesByReservation[it.id]?.paymentStatus?.name,
                        it.managerMemo,
                        it.teachingRequested,
                        it.waitlistPosition,
                        it.confirmedAt,
                        it.waitingAt,
                        it.promotedAt,
                        it.canceledAt,
                        it.createdAt,
                        it.updatedAt,
                        it.phoneShared,
                        it.phoneSharedAt
                    )
                }
            },
            eventParticipations = participants.map { participant ->
                val consents = consentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.id!!)
                    .map {
                        ConsentResponseData(
                            it.consentItem.id,
                            it.titleSnapshot,
                            it.agreed,
                            it.responseText,
                            it.documentVersion,
                            it.contentHash,
                            it.respondedAt,
                            it.ipAddress,
                            it.userAgent
                        )
                    }
                val drafts = consentDraftRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant.id!!)
                    .map {
                        ConsentDraftData(
                            it.consentItem.id,
                            it.consentItem.title,
                            it.agreed,
                            it.responseText,
                            it.documentVersion,
                            it.contentHash,
                            it.updatedAt
                        )
                    }
                val attendance = attendanceRepository.findByParticipant(participant).map {
                    AttendanceData(it.publicCode ?: "", it.status.name, it.markedAt, it.note, it.createdAt, it.updatedAt)
                }.orElse(null)
                EventParticipationData(
                    participant.publicCode ?: "",
                    participant.event.publicCode ?: "",
                    participant.event.title,
                    participant.status.name,
                    participant.paymentStatus?.name,
                    participant.managerMemo,
                    participant.joinedAt,
                    participant.cancelledAt,
                    participant.consentDueAt,
                    participant.consentCompletedAt,
                    participant.cancellationReason,
                    consents,
                    drafts,
                    attendance,
                    participant.createdAt,
                    participant.updatedAt
                )
            },
            organizerMemberships = organizerMembershipRepository.findByAccountId(accountId).map {
                OrganizerMembershipData(
                    it.eventOrganizerGroup.publicCode ?: "",
                    it.eventOrganizerGroup.name,
                    it.crew?.publicCode,
                    it.crew?.name,
                    it.role.name,
                    it.createdAt,
                    it.updatedAt
                )
            },
            organizerInvitations = organizerInvitationRepository
                .findAllByInvitedAccountIdOrderByCreatedAtAsc(accountId).map {
                    OrganizerInvitationData(
                        it.publicCode ?: "",
                        it.eventOrganizerGroup.publicCode ?: "",
                        it.eventOrganizerGroup.name,
                        it.invitedCrew.publicCode ?: "",
                        it.invitedCrew.name,
                        it.proposedRole.name,
                        it.status.name,
                        it.respondedAt,
                        it.createdAt,
                        it.updatedAt
                    )
                },
            organizerInviteLinksCreated = organizerInviteLinkRepository
                .findAllByCreatedByAccountIdOrderByCreatedAtAsc(accountId).map {
                    OrganizerInviteLinkData(
                        it.publicCode ?: "",
                        it.eventOrganizerGroup.publicCode ?: "",
                        it.eventOrganizerGroup.name,
                        it.proposedRole.name,
                        it.eligibilityPolicy.name,
                        it.expiresAt,
                        it.maxUses,
                        it.usedCount,
                        it.revokedAt,
                        it.createdAt,
                        it.updatedAt
                    )
                },
            restrictions = restrictionRepository.findAllByAccountIdOrderByCreatedAtAsc(accountId).map {
                RestrictionData(it.publicCode ?: "", it.type.name, it.reason, it.startsAt, it.endsAt, it.status.name, it.createdAt, it.updatedAt)
            },
            strikes = strikeRepository.findAllByAccountIdOrderByCreatedAtAsc(accountId).map {
                StrikeData(it.publicCode ?: "", it.event.publicCode ?: "", it.event.title, it.reason, it.severity, it.status.name, it.expiresAt, it.createdAt, it.updatedAt)
            },
            managerActivityLogs = managerActionLogRepository.findAllPersonalActivity(accountId).map {
                ManagerActivityLogData(
                    it.publicCode ?: "",
                    it.managerAccount.id == accountId,
                    it.targetAccount?.id == accountId,
                    it.event?.publicCode,
                    it.event?.title,
                    it.actionType,
                    it.reason,
                    it.createdAt
                )
            },
            directlyTargetedNotifications = notificationAccountTargetRepository
                .findAllByAccountIdOrderByNotificationPublishedAtAsc(accountId).map {
                    it.notification.toNotificationData()
                },
            notificationReceipts = notificationReceiptRepository.findAllByAccount_IdOrderByCreatedAtAsc(accountId).map {
                NotificationReceiptData(
                    it.notification!!.toNotificationData(),
                    it.readAt,
                    it.dismissedAt,
                    it.createdAt
                )
            }
        )
    }

    private fun com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage.toNotificationData() =
        NotificationData(
            publicCode ?: "",
            type,
            senderType.name,
            title,
            body,
            actionUrl,
            channels.map { it.name }.sorted(),
            publishedAt,
            expiresAt,
            createdAt
        )

    data class PersonalDataExport(
        val exportedAt: LocalDateTime,
        val account: AccountData,
        val profile: ProfileData?,
        val socialIdentities: List<SocialIdentityData>,
        val verifiedPhone: VerifiedPhoneData?,
        val phoneVerificationHistory: List<PhoneVerificationData>,
        val schoolEmailVerificationHistory: List<SchoolEmailVerificationData>,
        val phoneSharingAlways: Boolean,
        val consentHistory: List<AccountConsentData>,
        val crewMemberships: List<CrewMembershipData>,
        val crewApplications: List<CrewApplicationData>,
        val crewEventManagerAssignments: List<CrewEventManagerAssignmentData>,
        val reservations: List<ReservationData>,
        val eventParticipations: List<EventParticipationData>,
        val organizerMemberships: List<OrganizerMembershipData>,
        val organizerInvitations: List<OrganizerInvitationData>,
        val organizerInviteLinksCreated: List<OrganizerInviteLinkData>,
        val restrictions: List<RestrictionData>,
        val strikes: List<StrikeData>,
        val managerActivityLogs: List<ManagerActivityLogData>,
        val directlyTargetedNotifications: List<NotificationData>,
        val notificationReceipts: List<NotificationReceiptData>
    )

    data class AccountData(val accountId: Long?, val accountCode: String, val status: String, val userType: String, val universityVerificationStatus: String, val platformAdmin: Boolean, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class ProfileData(val displayName: String, val email: String?, val schoolCode: String?, val schoolName: String?, val studentNumber: String?, val gender: String, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class AccountConsentData(val kind: String, val agreed: Boolean, val documentVersion: String?, val recordedAt: LocalDateTime)
    data class SocialIdentityData(val provider: String, val providerUserId: String, val email: String?, val profileImageUrl: String?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class VerifiedPhoneData(val phoneNumber: String, val verifiedAt: LocalDateTime, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class PhoneVerificationData(val phoneNumber: String, val failedAttempts: Int, val expiresAt: LocalDateTime, val verifiedAt: LocalDateTime?, val consumedAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class SchoolEmailVerificationData(val schoolCode: String, val schoolName: String, val email: String, val failedAttempts: Int, val expiresAt: LocalDateTime, val verifiedAt: LocalDateTime?, val consumedAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class CrewMembershipData(val crewCode: String, val crewName: String, val role: String, val managerAccess: Boolean, val status: String, val joinedAt: LocalDateTime, val leftAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class CrewApplicationData(val applicationCode: String, val crewCode: String, val crewName: String, val status: String, val processedAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class CrewEventManagerAssignmentData(val crewCode: String, val crewName: String, val createdAt: LocalDateTime?)
    data class ReservationData(val reservationCode: String, val crewCode: String, val crewName: String, val date: String, val status: String, val paymentStatus: String?, val managerMemo: String?, val teachingRequested: Boolean, val waitlistPosition: Int?, val confirmedAt: LocalDateTime?, val waitingAt: LocalDateTime?, val promotedAt: LocalDateTime?, val canceledAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?, val phoneShared: Boolean, val phoneSharedAt: LocalDateTime?)
    data class EventParticipationData(val participantCode: String, val eventCode: String, val eventTitle: String, val status: String, val paymentStatus: String?, val managerMemo: String?, val joinedAt: LocalDateTime, val cancelledAt: LocalDateTime?, val consentDueAt: LocalDateTime?, val consentCompletedAt: LocalDateTime?, val cancellationReason: String?, val consentResponses: List<ConsentResponseData>, val consentDrafts: List<ConsentDraftData>, val attendance: AttendanceData?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class ConsentResponseData(val consentItemId: Long?, val title: String, val agreed: Boolean?, val responseText: String?, val documentVersion: Int, val contentHash: String, val respondedAt: LocalDateTime, val ipAddress: String?, val userAgent: String?)
    data class ConsentDraftData(val consentItemId: Long?, val title: String, val agreed: Boolean?, val responseText: String?, val documentVersion: Int, val contentHash: String, val updatedAt: LocalDateTime?)
    data class AttendanceData(val attendanceCode: String, val status: String, val markedAt: LocalDateTime?, val note: String?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class OrganizerMembershipData(val groupCode: String, val groupName: String, val crewCode: String?, val crewName: String?, val role: String, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class OrganizerInvitationData(val invitationCode: String, val groupCode: String, val groupName: String, val crewCode: String, val crewName: String, val proposedRole: String, val status: String, val respondedAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class OrganizerInviteLinkData(val inviteLinkCode: String, val groupCode: String, val groupName: String, val proposedRole: String, val eligibilityPolicy: String, val expiresAt: LocalDateTime, val maxUses: Int?, val usedCount: Int, val revokedAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class RestrictionData(val restrictionCode: String, val type: String, val reason: String, val startsAt: LocalDateTime, val endsAt: LocalDateTime, val status: String, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class StrikeData(val strikeCode: String, val eventCode: String, val eventTitle: String, val reason: String, val severity: Int, val status: String, val expiresAt: LocalDateTime?, val createdAt: LocalDateTime?, val updatedAt: LocalDateTime?)
    data class ManagerActivityLogData(val logCode: String, val performedByUser: Boolean, val targetedUser: Boolean, val eventCode: String?, val eventTitle: String?, val actionType: String, val reason: String, val createdAt: LocalDateTime?)
    data class NotificationData(val notificationCode: String, val type: String, val senderType: String, val title: String, val body: String, val actionUrl: String?, val channels: List<String>, val publishedAt: LocalDateTime, val expiresAt: LocalDateTime?, val createdAt: LocalDateTime?)
    data class NotificationReceiptData(val notification: NotificationData, val readAt: LocalDateTime?, val dismissedAt: LocalDateTime?, val createdAt: LocalDateTime?)
}
