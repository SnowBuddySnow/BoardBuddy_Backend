package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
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
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class PersonalDataExportServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var socialIdentityRepository: SocialIdentityRepository
    @Mock lateinit var phoneIdentityRepository: VerifiedPhoneIdentityRepository
    @Mock lateinit var phoneVerificationChallengeRepository: PhoneVerificationChallengeRepository
    @Mock lateinit var schoolEmailVerificationChallengeRepository: SchoolEmailVerificationChallengeRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var applicationRepository: MembershipApplicationRepository
    @Mock lateinit var crewEventManagerAssignmentRepository: CrewEventManagerAssignmentRepository
    @Mock lateinit var bookingRepository: ReservationBookingRepository
    @Mock lateinit var stayChargeRepository: StayChargeRepository
    @Mock lateinit var participantRepository: EventParticipantRepository
    @Mock lateinit var consentRepository: EventParticipantConsentRepository
    @Mock lateinit var consentDraftRepository: EventParticipantConsentDraftRepository
    @Mock lateinit var attendanceRepository: AttendanceRecordRepository
    @Mock lateinit var organizerMembershipRepository: EventOrganizerGroupMembershipRepository
    @Mock lateinit var organizerInvitationRepository: EventOrganizerGroupInvitationRepository
    @Mock lateinit var organizerInviteLinkRepository: EventOrganizerGroupInviteLinkRepository
    @Mock lateinit var restrictionRepository: RestrictionRepository
    @Mock lateinit var strikeRepository: StrikeRepository
    @Mock lateinit var managerActionLogRepository: ManagerActionLogRepository
    @Mock lateinit var notificationAccountTargetRepository: NotificationAccountTargetRepository
    @Mock lateinit var notificationReceiptRepository: NotificationReceiptRepository
    @Mock lateinit var accountConsentRepository: AccountConsentRepository

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-20T04:00:00Z"), ZoneOffset.UTC)
    private lateinit var service: PersonalDataExportService

    @BeforeEach
    fun setUp() {
        service = PersonalDataExportService(
            accountRepository,
            profileRepository,
            socialIdentityRepository,
            phoneIdentityRepository,
            phoneVerificationChallengeRepository,
            schoolEmailVerificationChallengeRepository,
            membershipRepository,
            applicationRepository,
            crewEventManagerAssignmentRepository,
            bookingRepository,
            stayChargeRepository,
            participantRepository,
            consentRepository,
            consentDraftRepository,
            attendanceRepository,
            organizerMembershipRepository,
            organizerInvitationRepository,
            organizerInviteLinkRepository,
            restrictionRepository,
            strikeRepository,
            managerActionLogRepository,
            notificationAccountTargetRepository,
            notificationReceiptRepository,
            fixedClock,
            accountConsentRepository
        )
    }

    @Test
    fun exportThrowsNotFoundForUnknownAccount() {
        whenever(accountRepository.findById(404L)).thenReturn(Optional.empty())

        assertThatThrownBy { service.export(404L) }
            .isInstanceOf(ResourceNotFoundException::class.java)
    }

    @Test
    fun exportAssemblesAccountProfileVerifiedPhoneAndEmptyCollections() {
        val account = Account(
            id = 77L,
            status = AccountStatus.ACTIVE,
            userType = AccountType.KUSBF,
            universityVerificationStatus = UniversityVerificationStatus.VERIFIED
        )
        val school = School(id = 3L, name = "BoardBuddy University")
        val profile = AccountProfile(
            accountId = 77L,
            account = account,
            displayName = "Hong Gil Dong",
            email = "hong@bbu.ac.kr",
            school = school,
            studentNumber = "20261234",
            gender = ProfileGender.MALE
        )
        val phone = VerifiedPhoneIdentity(
            account = account,
            normalizedPhoneNumber = "+821012345678",
            verifiedAt = LocalDateTime.of(2026, 10, 1, 12, 0)
        )

        whenever(accountRepository.findById(77L)).thenReturn(Optional.of(account))
        whenever(profileRepository.findByAccount(account)).thenReturn(Optional.of(profile))
        whenever(participantRepository.findAllByAccountIdOrderByJoinedAtAsc(77L)).thenReturn(emptyList())
        whenever(socialIdentityRepository.findAllByAccountId(77L)).thenReturn(emptyList())
        whenever(phoneIdentityRepository.findByAccountId(77L)).thenReturn(Optional.of(phone))
        whenever(phoneVerificationChallengeRepository.findAllByRequestedAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(schoolEmailVerificationChallengeRepository.findAllByAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(membershipRepository.findAllByAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(applicationRepository.findAllByAccountOrderByCreatedAtDesc(account)).thenReturn(emptyList())
        whenever(crewEventManagerAssignmentRepository.findByAccountId(77L)).thenReturn(emptyList())
        whenever(bookingRepository.findAllPersonalBookings(77L)).thenReturn(emptyList())
        whenever(organizerMembershipRepository.findByAccountId(77L)).thenReturn(emptyList())
        whenever(organizerInvitationRepository.findAllByInvitedAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(organizerInviteLinkRepository.findAllByCreatedByAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(restrictionRepository.findAllByAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(strikeRepository.findAllByAccountIdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())
        whenever(managerActionLogRepository.findAllPersonalActivity(77L)).thenReturn(emptyList())
        whenever(notificationAccountTargetRepository.findAllByAccountIdOrderByNotificationPublishedAtAsc(77L)).thenReturn(emptyList())
        whenever(notificationReceiptRepository.findAllByAccount_IdOrderByCreatedAtAsc(77L)).thenReturn(emptyList())

        val export = service.export(77L)

        assertThat(export.exportedAt).isEqualTo(LocalDateTime.now(fixedClock))
        assertThat(export.account.accountId).isEqualTo(77L)
        assertThat(export.account.universityVerificationStatus).isEqualTo("VERIFIED")
        assertThat(export.profile?.displayName).isEqualTo("Hong Gil Dong")
        assertThat(export.profile?.schoolName).isEqualTo("BoardBuddy University")
        assertThat(export.verifiedPhone?.phoneNumber).isEqualTo("+821012345678")
        assertThat(export.eventParticipations).isEmpty()
    }
}
