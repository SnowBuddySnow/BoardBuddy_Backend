package com.boardbuddy.boardbuddyserver.account.ui

import com.fasterxml.jackson.annotation.JsonProperty
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.application.PersonalDataExportService
import com.boardbuddy.boardbuddyserver.account.application.AccountDeletionService
import com.boardbuddy.boardbuddyserver.account.application.AccountService
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@RestController
@RequestMapping("/api/users")
class UserController(
    private val accountRepository: AccountRepository,
    private val profileRepository: AccountProfileRepository,
    private val socialIdentityRepository: SocialIdentityRepository,
    private val phoneIdentityRepository: VerifiedPhoneIdentityRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val bookingRepository: ReservationBookingRepository,
    private val personalDataExportService: PersonalDataExportService,
    private val accountDeletionService: AccountDeletionService,
    private val accountService: AccountService
) {

    @GetMapping("/me")
    @Transactional(readOnly = true)
    fun me(@CurrentAccount accountId: Long): ApiResponse<UserResponse> {
        val account = requireAccount(accountId)
        val profile = profileRepository.findByAccount(account).orElse(null)
        val identities = socialIdentityRepository.findAllByAccountId(accountId)
        val phone = phoneIdentityRepository.findByAccountId(accountId).orElse(null)
        val membership = membershipRepository
            .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
            .orElse(null)
        return ApiResponse.success(200, "Current user", UserResponse.from(account, profile, identities, phone, membership))
    }

    @GetMapping("/me/reservations")
    @Transactional(readOnly = true)
    fun myReservations(@CurrentAccount accountId: Long): ApiResponse<List<MyReservationResponse>> {
        requireAccount(accountId)
        val reservations = bookingRepository
            .findAllByParticipantAccountIdAndStatusNotInOrderByReservationDayReservationDateAsc(
                accountId,
                ReservationStatus.INACTIVE
            )
            .map { MyReservationResponse.from(it) }
        return ApiResponse.success(200, "Current reservations", reservations)
    }

    @GetMapping("/me/personal-data")
    fun personalData(
        @CurrentAccount accountId: Long
    ): ApiResponse<PersonalDataExportService.PersonalDataExport> {
        return ApiResponse.success(200, "Personal data export", personalDataExportService.export(accountId))
    }

    /** 전화번호 제공: 항상 동의 (true) or ask each time I book (false). */
    @PutMapping("/me/phone-sharing")
    fun updatePhoneSharing(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: PhoneSharingRequest
    ): ApiResponse<PhoneSharingView> {
        val always = accountService.updatePhoneSharing(accountId, request.always, request.version)
        return ApiResponse.success(200, "Phone sharing updated", PhoneSharingView(always))
    }

    data class PhoneSharingRequest(
        val always: Boolean = false,
        @field:Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}") val version: String? = null
    )

    data class PhoneSharingView(val always: Boolean)

    @DeleteMapping("/me")
    fun deleteMe(@CurrentAccount accountId: Long): ApiResponse<Void?> {
        accountDeletionService.deleteForFreshSignup(accountId)
        return ApiResponse.success(200, "Account deleted", null)
    }

    private fun requireAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
    }

    data class CrewSummary(val crewId: Long?, val crewCode: String, val crewName: String)

    data class UserResponse(
        val userId: Long?,
        val userCode: String,
        val name: String,
        val email: String,
        val role: String,
        val userType: String,
        val universityVerificationStatus: String,
        val birthDate: String,
        val school: String,
        val studentId: String,
        val gender: String,
        val phoneNumber: String,
        val profileImageUrl: String,
        val socialId: String,
        val socialProvider: String,
        val socialProviders: List<String>,
        val phoneSharingAlways: Boolean,
        @get:JsonProperty("registered") val isRegistered: Boolean,
        val createdAt: LocalDateTime?,
        val updatedAt: LocalDateTime?,
        val crew: CrewSummary?
    ) {
        companion object {
            fun from(
                account: Account,
                profile: AccountProfile?,
                identities: List<SocialIdentity>,
                phone: VerifiedPhoneIdentity?,
                membership: CrewMembership?
            ): UserResponse {
                val primaryIdentity = identities.firstOrNull()
                return UserResponse(
                    account.id,
                    account.publicCode ?: "",
                    profile?.displayName ?: "",
                    profile?.email ?: "",
                    membership?.role?.name ?: "MEMBER",
                    account.userType.name,
                    account.universityVerificationStatus.name,
                    "",
                    profile?.school?.name ?: "",
                    profile?.studentNumber ?: "",
                    profile?.gender?.name ?: "",
                    phone?.normalizedPhoneNumber ?: "",
                    primaryIdentity?.profileImageUrl ?: "",
                    primaryIdentity?.providerUserId ?: "",
                    primaryIdentity?.provider?.name ?: "",
                    identities.map { it.provider.name }.distinct().sorted(),
                    profile?.phoneSharingAlways == true,
                    account.isActive(),
                    account.createdAt,
                    account.updatedAt,
                    membership?.let {
                        CrewSummary(
                            it.crew.id,
                            it.crew.publicCode ?: "",
                            it.crew.name
                        )
                    }
                )
            }
        }
    }

    data class MyReservationResponse(
        val date: String,
        val status: String,
        val reservation_id: Long?,
        val reservation_code: String,
        val crew_id: Long?,
        val crew_code: String,
        val created_at: LocalDateTime?,
        val teaching: Boolean,
        val waiting_order: Int?
    ) {
        companion object {
            fun from(booking: ReservationBooking): MyReservationResponse {
                return MyReservationResponse(
                    booking.reservationDay.reservationDate.toString(),
                    booking.status.name.lowercase(),
                    booking.id,
                    booking.publicCode ?: "",
                    booking.bookingCrew.id,
                    booking.bookingCrew.publicCode ?: "",
                    booking.createdAt,
                    booking.teachingRequested,
                    booking.waitlistPosition
                )
            }
        }
    }
}
