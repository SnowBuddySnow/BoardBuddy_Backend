package com.boardbuddy.boardbuddyserver.crew.application

import com.fasterxml.jackson.annotation.JsonProperty
import com.boardbuddy.boardbuddyserver.account.application.PhoneSharingConsentService
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerified
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.event.EventListener
import org.springframework.context.ApplicationEventPublisher
import com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

@Service
class CrewService(
    private val accountRepository: AccountRepository,
    private val profileRepository: AccountProfileRepository,
    private val crewRepository: CoreCrewRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val applicationRepository: MembershipApplicationRepository,
    private val bookingRepository: ReservationBookingRepository,
    private val seasonHouseCrewRepository: SeasonHouseCrewRepository,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
    private val initialPasses: InitialSeasonPassService,
    private val phoneSharing: PhoneSharingConsentService
) {

    @Value("\${boardbuddy.features.crew-school-verification-enforced:false}")
    private var schoolVerificationEnforcementEnabled: Boolean = false

    @Transactional(readOnly = true)
    fun getCrew(accountId: Long, crewId: Long): CrewView {
        val account = requireAccount(accountId)
        val crew = requireCrew(crewId)
        val currentMembership = requireCrewAccess(account, crew)
        val memberships = membershipRepository.findAllByCrewAndStatus(
            crew,
            CrewMembershipStatus.ACTIVE
        )
        val captainName = memberships.stream()
            .filter { it.role == CrewRole.CREW_CAPTAIN }
            .map { it.account }
            .map { profileRepository.findByAccount(it) }
            .flatMap { it.stream() }
            .map { it.displayName }
            .findFirst()
            .orElse("")
        val activeLink = seasonHouseCrewRepository.findByCrewIdAndStatus(crewId, SeasonHouseCrewStatus.ACTIVE).orElse(null)
        val shared = activeLink?.seasonHouse?.id?.let {
            seasonHouseCrewRepository.countBySeasonHouseIdAndStatus(it, SeasonHouseCrewStatus.ACTIVE) > 1
        } ?: false
        return CrewView.from(
            crew = crew,
            membership = currentMembership,
            captainName = captainName,
            memberCount = memberships.size,
            schoolVerificationEnforcementEnabled = schoolVerificationEnforcementEnabled,
            seasonHouseId = activeLink?.seasonHouse?.id,
            seasonHouseName = activeLink?.seasonHouse?.name,
            seasonHouseShared = shared
        )
    }

    @Transactional(readOnly = true)
    fun listMembers(accountId: Long, crewId: Long, managersOnly: Boolean): List<MemberView> {
        val account = requireAccount(accountId)
        val crew = requireCrew(crewId)
        requireCrewAccess(account, crew)
        if (crew.unmanaged && !account.isPlatformAdmin) throw ForbiddenException("크루 운영 시작 후 멤버를 볼 수 있어요.")
        var memberships = membershipRepository.findAllByCrewAndStatus(
            crew,
            CrewMembershipStatus.ACTIVE
        )
        if (managersOnly) {
            memberships = memberships.filter { it.hasManagerAccess() }
        }
        val profiles = profiles(memberships)
        return memberships.map { membership ->
            MemberView.from(
                membership,
                profiles[membership.account.id]
            )
        }
    }

    @Transactional(readOnly = true)
    fun listApplications(accountId: Long, crewId: Long): List<ApplicationView> {
        val crew = requireManagedCrew(accountId, crewId)
        return applicationRepository
            .findAllByCrewAndStatusOrderByCreatedAtAsc(crew, MembershipApplicationStatus.PENDING)
            .map { application ->
                ApplicationView.from(
                    application,
                    profileRepository.findByAccount(application.account).orElse(null)
                )
            }
    }

    @Transactional(readOnly = true)
    fun listMyApplications(accountId: Long): List<MyApplicationView> {
        val account = requireAccount(accountId)
        return applicationRepository.findAllByAccountOrderByCreatedAtDesc(account)
            .map { MyApplicationView.from(it) }
    }

    @Transactional(readOnly = true)
    fun discoverCrews(accountId: Long, query: String?): List<CrewDiscoveryView> {
        requireAccount(accountId)
        val normalizedQuery = query?.trim()?.lowercase(Locale.ROOT) ?: ""
        return crewRepository.findAllByStatusAndApprovalStatusOrderByNameAsc(
            CrewStatus.ACTIVE,
            CrewApprovalStatus.APPROVED
        ).filter { crew ->
            normalizedQuery.isEmpty()
                || containsIgnoreCase(crew.name, normalizedQuery)
                || containsIgnoreCase(crew.publicCode, normalizedQuery)
                || (crew.affiliatedSchool != null && containsIgnoreCase(crew.affiliatedSchool?.name, normalizedQuery))
        }.map { crew ->
            CrewDiscoveryView.from(
                crew,
                membershipRepository.countByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE),
                schoolVerificationEnforcementEnabled
            )
        }
    }

    @Transactional
    fun apply(accountId: Long, crewId: Long): JoinResult {
        val account = accountRepository.findForCrewJoin(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        if (!account.isActive()) throw ForbiddenException("Complete your profile before applying")
        // Serialize instant admission with the first captain assignment.
        val crew = crewRepository.findForInvitation(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        if (!crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED) {
            throw IllegalStateException("Crew is not active")
        }
        // Crew search no longer asks for a PIN; a crew that takes no requests is joined by invitation only.
        if (crew.joinRequestsClosed) throw IllegalStateException("This crew is not accepting join requests")
        requireSchoolVerificationIfConfigured(account, crew)
        if (membershipRepository.findForCrewJoin(account, CrewMembershipStatus.ACTIVE).isPresent) {
            throw IllegalStateException("Account already belongs to a crew")
        }
        val pending = applicationRepository.findAllByAccountAndCrewAndStatus(account, crew, MembershipApplicationStatus.PENDING)
        if ((crew.unmanaged || crew.inviteLinkAutoJoinEnabled || canAutomaticallyJoin(account, crew)) && pending.none { it.requiresOperatorApproval }) {
            val now = LocalDateTime.now(clock)
            val joinedMembership = CrewMembership(
                account = account,
                crew = crew,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = now
            )
            membershipRepository.save(joinedMembership)
            if (!crew.unmanaged) initialPasses.assign(joinedMembership, accountId)
            if (pending.isEmpty()) {
                applicationRepository.save(
                    MembershipApplication(account = account, crew = crew, status = MembershipApplicationStatus.PENDING)
                        .apply { approveAutomatically(now) }
                )
            } else {
                pending.forEach { it.approveAutomatically(now) }
            }
            return JoinResult(crewId, JoinStatus.JOINED)
        }
        if (applicationRepository.existsByAccountAndCrewAndStatus(
                account,
                crew,
                MembershipApplicationStatus.PENDING
            )
        ) {
            throw IllegalStateException("A pending application already exists")
        }
        applicationRepository.save(
            MembershipApplication(
                account = account,
                crew = crew,
                status = MembershipApplicationStatus.PENDING
            )
        )
        return JoinResult(crewId, JoinStatus.PENDING)
    }

    /** Only applications already submitted from crew search are eligible. */
    @EventListener
    @Transactional
    fun approveAfterSchoolVerification(event: SchoolEmailVerified) {
        val account = accountRepository.findForCrewJoin(event.accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        if (membershipRepository.findForCrewJoin(account, CrewMembershipStatus.ACTIVE).isPresent) return
        val pending = applicationRepository.findAllByAccountOrderByCreatedAtDesc(account)
            .filter { it.status == MembershipApplicationStatus.PENDING && !it.requiresOperatorApproval }
        // Preserve the one-active-crew rule; honor the earliest eligible application.
        val target = pending.asReversed().firstOrNull {
            it.crew.isActive() && it.crew.approvalStatus == CrewApprovalStatus.APPROVED &&
                canAutomaticallyJoin(account, it.crew)
        } ?: return
        val now = LocalDateTime.now(clock)
        val joinedMembership = CrewMembership(
            account = account,
            crew = target.crew,
            role = CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = now
        )
        membershipRepository.save(joinedMembership)
        initialPasses.assign(joinedMembership, event.accountId)
        pending.filter { it.crew.id == target.crew.id }.forEach { it.approveAutomatically(now) }
    }

    @Transactional
    fun withdrawApplication(accountId: Long, applicationId: Long) {
        val account = accountRepository.findForCrewJoin(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val application = applicationRepository.findForProcessing(applicationId, account)
            .orElseThrow { ResourceNotFoundException("Crew application not found") }
        application.cancel(LocalDateTime.now(clock))
    }

    @Transactional
    fun leaveCrew(accountId: Long, crewId: Long) {
        accountRepository.findForCrewJoin(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        val membership = membershipRepository.lockActiveMember(crewId, accountId)
            .orElseThrow { ResourceNotFoundException("Active crew membership not found") }
        if (membership.role == CrewRole.CREW_CAPTAIN) {
            throw IllegalStateException("Crew captain must transfer captaincy before leaving the crew")
        }
        membership.leave(LocalDateTime.now(clock))
        phoneSharing.endWithMembership(accountId)
    }

    @Transactional
    fun processApplication(accountId: Long, crewId: Long, applicationId: Long, approve: Boolean) {
        val crew = requireManagedCrew(accountId, crewId)
        val processorAccount = requireAccount(accountId)
        val processor = membershipRepository
            .findByAccountAndCrewAndStatus(processorAccount, crew, CrewMembershipStatus.ACTIVE)
            .orElseThrow { ForbiddenException("Crew manager membership required") }
        // Match every join/override/cancel path: lock the applicant before reading application state.
        val applicantId = applicationRepository.findApplicantId(applicationId, crewId)
            ?: throw ResourceNotFoundException("Crew application not found")
        val applicant = accountRepository.findForCrewJoin(applicantId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val application = applicationRepository.findForProcessing(applicationId, applicant)
            .filter { it.crew.id == crewId }
            .orElseThrow { ResourceNotFoundException("Crew application not found") }
        val now = LocalDateTime.now(clock)
        if (application.status != MembershipApplicationStatus.PENDING) {
            throw IllegalStateException("Only pending applications can be processed")
        }
        if (approve) {
            if (!application.account.isActive() || !crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED) {
                throw ForbiddenException("An active applicant and approved crew are required")
            }
            requireSchoolVerificationIfConfigured(application.account, crew)
            if (membershipRepository.findForCrewJoin(
                    application.account,
                    CrewMembershipStatus.ACTIVE
                ).isPresent
            ) {
                throw IllegalStateException("Applicant already belongs to a crew")
            }
            val joinedMembership = CrewMembership(
                account = application.account,
                crew = crew,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = now
            )
            membershipRepository.save(joinedMembership)
            initialPasses.assign(joinedMembership, accountId)
            application.approve(processor, now)
        } else {
            application.reject(processor, now)
        }
        events.publishEvent(CrewApplicationResolved(application.account.id!!, crew.name, approve))
    }

    @Transactional
    fun update(accountId: Long, crewId: Long, command: UpdateCrewCommand) {
        val actor = requireManagedMembership(accountId, crewId)
        val crew = actor.crew
        require(listOf(
            command.reservationOpenDay, command.reservationOpenTime, command.reservationOpenOffsetDays,
            command.reservationPeriodLimitDays, command.reservationWindowDays, command.reservationAlwaysOpen,
            command.dailyCapacity, command.capacityLimited, command.seasonHouseGuestEnabled, command.teachingEnabled
        ).all { it == null }) { "시즌방 정책은 시즌방 설정 API에서 변경해 주세요." }
        val updatedName = if (actor.role == CrewRole.CREW_CAPTAIN) firstNonBlank(command.name, command.crewName) else null
        command.inviteLinkAutoJoinEnabled?.let { crew.inviteLinkAutoJoinEnabled = it }
        crew.updateCrewIdentity(updatedName, command.verifiedSchoolAutoJoinEnabled)
    }

    @Transactional
    fun resetPin(accountId: Long, crewId: Long): String {
        val crew = requireCaptain(accountId, crewId).crew
        val pin = CrewPinGenerator.generate()
        crew.resetPin(pin, PIN_ENCODER.encode(pin)!!)
        return pin
    }

    @Transactional
    fun promote(accountId: Long, crewId: Long, targetAccountId: Long) {
        updateManagerRole(accountId, crewId, targetAccountId, CrewRole.CREW_MANAGER)
    }

    @Transactional
    fun demote(accountId: Long, crewId: Long, targetAccountId: Long) {
        updateManagerRole(accountId, crewId, targetAccountId, CrewRole.CREW_MEMBER)
    }

    private fun updateManagerRole(accountId: Long, crewId: Long, targetAccountId: Long, role: CrewRole) {
        val crew = crewRepository.findForInvitation(crewId).orElseThrow { ResourceNotFoundException("Crew not found") }
        check(!crew.unmanaged) { "먼저 크루장을 지정해 주세요." }
        if (!requireAccount(accountId).isPlatformAdmin) {
            requireCaptain(accountId, crewId)
        }
        val target = membershipRepository.lockActiveMember(crewId, targetAccountId)
            .orElseThrow { ResourceNotFoundException("Active crew membership not found") }
        if (target.role != CrewRole.CREW_CAPTAIN) {
            target.changeRole(role)
        }
    }

    @Transactional(readOnly = true)
    fun usage(accountId: Long, crewId: Long): List<UsageView> {
        requireManagedCrew(accountId, crewId)
        val counts = bookingRepository
            .findAllByBookingCrewIdAndStatusNotIn(crewId, ReservationStatus.INACTIVE)
            .filter { it.participantAccount != null }
            .groupingBy { it.participantAccount!!.id!! }
            .eachCount()
        return listMembers(accountId, crewId, false).map { member ->
            UsageView(
                user_id = member.user_id,
                name = member.name,
                usage_count = counts[member.user_id]?.toLong() ?: 0L,
                profile_image_url = null
            )
        }
    }

    @Transactional(readOnly = true)
    fun calendar(accountId: Long, crewId: Long, date: LocalDate, includeMine: Boolean): CalendarView {
        requireCrewAccess(accountId, crewId)
        val link = seasonHouseCrewRepository.findByCrewIdAndStatus(crewId, SeasonHouseCrewStatus.ACTIVE).orElse(null)
            ?: return CalendarView(emptyList(), emptyList())
        val house = link.seasonHouse
        val houseId = house.id!!
        val links = seasonHouseCrewRepository.findAllBySeasonHouseIdAndStatusOrderByIdAsc(houseId, SeasonHouseCrewStatus.ACTIVE)
        val linksByCrewId = links.associateBy { it.crew.id }
        val from = date.withDayOfMonth(1)
        val until = from.plusMonths(1)
        val capacity = maxOf(1, house.dailyCapacity)

        val byCrewDate = bookingRepository
            .countCalendarBookingsBySeasonHouseAndCrew(houseId, from, until, ReservationStatus.CONFIRMED)
            .groupBy { it.reservationDate }

        val days = bookingRepository.countCalendarBookingsBySeasonHouse(houseId, from, until, ReservationStatus.CONFIRMED)
            .map { row ->
                val crewCounts = byCrewDate[row.reservationDate].orEmpty().map { cc ->
                    val crewLink = linksByCrewId[cc.crewId]
                    CrewDayCount(
                        crew_id = cc.crewId,
                        short_name = crewLink?.effectiveDisplayLabel() ?: "크루",
                        color = crewLink?.badgeColor?.name ?: "BLUE",
                        count = cc.confirmedCount
                    )
                }
                CalendarDayView(
                    date = row.reservationDate,
                    occupancy_status = occupancy(row.confirmedCount, capacity),
                    confirmed_count = row.confirmedCount,
                    crew_counts = crewCounts
                )
            }
        val mine = if (includeMine) bookingRepository.findOwnCalendarBookingsBySeasonHouse(
            houseId, accountId, from, until, ReservationStatus.INACTIVE
        ).map { CalendarReservationView.from(it) } else emptyList()
        return CalendarView(
            calendar = days,
            my_reservations = mine,
            season_house_id = houseId,
            season_house_name = house.name,
            shared = links.size > 1,
            capacity = house.dailyCapacity
        )
    }

    @Transactional(readOnly = true)
    fun myCalendar(accountId: Long, crewId: Long, date: LocalDate): MyCalendarView {
        val calendar = calendar(accountId, crewId, date, true)
        val usageCount = bookingRepository.countByBookingCrewIdAndParticipantAccountIdAndStatusNotIn(
            crewId, accountId, ReservationStatus.INACTIVE)
        return MyCalendarView(calendar.my_reservations, usageCount)
    }

    private fun occupancy(confirmedCount: Long, capacity: Int): String {
        val ratio = confirmedCount.toDouble() / capacity
        if (ratio >= 0.8) return "HIGH"
        if (ratio >= 0.5) return "MEDIUM"
        return "LOW"
    }

    private fun profiles(memberships: List<CrewMembership>): Map<Long, AccountProfile> {
        return memberships.mapNotNull { it.account.id }
            .let { accountIds ->
                if (accountIds.isEmpty()) emptyMap()
                else profileRepository.findByAccountIdIn(accountIds).associateBy { it.accountId!! }
            }
    }

    private fun requireCrewAccess(accountId: Long, crewId: Long) {
        requireCrewAccess(requireAccount(accountId), requireCrew(crewId))
    }

    private fun requireCrewAccess(account: Account, crew: CoreCrew): CrewMembership? {
        val membership = membershipRepository.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE).orElse(null)
        if (!account.isPlatformAdmin && membership == null) {
            throw ForbiddenException("Crew access is required")
        }
        return membership
    }

    private fun requireManagedCrew(accountId: Long, crewId: Long): CoreCrew {
        return requireManagedMembership(accountId, crewId).crew
    }

    private fun requireManagedMembership(accountId: Long, crewId: Long): CrewMembership {
        val membership = membershipRepository.findByAccountAndCrewAndStatus(
            requireAccount(accountId),
            requireCrew(crewId),
            CrewMembershipStatus.ACTIVE
        ).orElseThrow { ForbiddenException("Crew manager membership required") }
        if (!membership.hasManagerAccess()) {
            throw ForbiddenException("Crew manager membership required")
        }
        return membership
    }

    private fun requireCaptain(accountId: Long, crewId: Long): CrewMembership {
        val membership = membershipRepository.findByAccountAndCrewAndStatus(
            requireAccount(accountId),
            requireCrew(crewId),
            CrewMembershipStatus.ACTIVE
        ).orElseThrow { ForbiddenException("Crew captain membership required") }
        if (membership.role != CrewRole.CREW_CAPTAIN) {
            throw ForbiddenException("Crew captain membership required")
        }
        return membership
    }

    private fun requireAccount(id: Long): Account {
        return accountRepository.findById(id)
            .orElseThrow { ResourceNotFoundException("Account not found") }
    }

    private fun requireCrew(id: Long): CoreCrew {
        return crewRepository.findById(id)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
    }

    private fun firstNonBlank(first: String?, second: String?): String? {
        if (!first.isNullOrBlank()) return first
        return if (!second.isNullOrBlank()) second else null
    }

    private fun containsIgnoreCase(value: String?, normalizedQuery: String): Boolean {
        return value != null && value.lowercase(Locale.ROOT).contains(normalizedQuery)
    }

    /** Whether [processApplication] could approve this pending application without throwing. */
    @Transactional(readOnly = true)
    fun canApprove(application: MembershipApplication): Boolean {
        val crew = application.crew
        val account = application.account
        if (!account.isActive() || !crew.isActive() || crew.approvalStatus != CrewApprovalStatus.APPROVED) return false
        if (schoolVerificationEnforcementEnabled && !crew.verifiedSchoolAutoJoinEnabled && crew.isSchoolVerificationRequired() &&
            account.universityVerificationStatus != UniversityVerificationStatus.VERIFIED) return false
        return membershipRepository.findForCrewJoin(account, CrewMembershipStatus.ACTIVE).isEmpty
    }

    private fun requireSchoolVerificationIfConfigured(account: Account, crew: CoreCrew) {
        if (schoolVerificationEnforcementEnabled && !crew.verifiedSchoolAutoJoinEnabled && crew.isSchoolVerificationRequired() &&
            account.universityVerificationStatus != UniversityVerificationStatus.VERIFIED) {
            throw IllegalStateException("School verification is required to join this crew")
        }
    }

    private fun canAutomaticallyJoin(account: Account, crew: CoreCrew): Boolean {
        if (!crew.verifiedSchoolAutoJoinEnabled || !account.isActive() || account.userType != AccountType.KUSBF ||
            account.universityVerificationStatus != UniversityVerificationStatus.VERIFIED) return false
        val schoolId = crew.affiliatedSchool?.id ?: return false
        return profileRepository.findByAccount(account).orElse(null)?.school?.id == schoolId
    }

    companion object {
        private val PIN_ENCODER = BCryptPasswordEncoder()
    }

    enum class JoinStatus { JOINED, PENDING }

    data class JoinResult(val crewId: Long, val status: JoinStatus)

    data class UpdateCrewCommand(
        val name: String?,
        val crewName: String?,
        val reservationOpenDay: DayOfWeek?,
        val reservationOpenTime: LocalTime?,
        val reservationOpenOffsetDays: Int?,
        val reservationPeriodLimitDays: Int?,
        val dailyCapacity: Int?,
        val capacityLimited: Boolean?,
        val schoolVerificationRequired: Boolean?,
        val verifiedSchoolAutoJoinEnabled: Boolean? = null,
        val seasonHouseGuestEnabled: Boolean? = null,
        val teachingEnabled: Boolean? = null,
        val reservationWindowDays: Int? = null,
        val reservationAlwaysOpen: Boolean? = null,
        val inviteLinkAutoJoinEnabled: Boolean? = null
    )

    data class CrewView(
        val crewId: Long?,
        val crew_id: Long?,
        val crewCode: String,
        val crewName: String,
        val name: String,
        val univ: String,
        val status: String,
        val role: String?,
        val crewPin: String?,
        val reservation_day: DayOfWeek?,
        val reservation_time: LocalTime?,
        val reservation_offset: Int?,
        val reservationOpenDay: DayOfWeek?,
        val reservationOpenTime: LocalTime?,
        val reservationOpenOffsetDays: Int?,
        val reservationPeriodLimitDays: Int,
        val dailyCapacity: Int,
        val created_at: LocalDateTime?,
        val updated_at: LocalDateTime?,
        val president_name: String,
        val member_count: Int,
        val profile_image_url: String?,
        @get:JsonProperty("capacityLimited") val isCapacityLimited: Boolean,
        val kusbfAssociated: Boolean,
        val seasonHouseActive: Boolean,
        val seasonHouseGuestEnabled: Boolean,
        val teachingEnabled: Boolean,
        val reservationWindowDays: Int?,
        val seasonHouseId: Long? = null,
        val seasonHouseName: String? = null,
        val seasonHouseShared: Boolean = false,
        val schoolVerificationRequired: Boolean,
        val verifiedSchoolAutoJoinEnabled: Boolean,
        val schoolVerificationEnforcementEnabled: Boolean = false,
        val configuredSchoolVerificationRequired: Boolean = schoolVerificationRequired,
        val inviteLinkAutoJoinEnabled: Boolean = false,
        val unmanaged: Boolean = false,
        val joinRequestsClosed: Boolean = false
    ) {
        companion object {
            fun from(
                crew: CoreCrew,
                membership: CrewMembership?,
                captainName: String,
                memberCount: Int,
                schoolVerificationEnforcementEnabled: Boolean = false,
                seasonHouseId: Long? = crew.activeSeasonHouseLink()?.seasonHouse?.id,
                seasonHouseName: String? = crew.activeSeasonHouseLink()?.seasonHouse?.name,
                seasonHouseShared: Boolean = false
            ): CrewView {
                return CrewView(
                    crewId = crew.id,
                    crew_id = crew.id,
                    crewCode = crew.publicCode ?: "",
                    crewName = crew.name,
                    name = crew.name,
                    univ = crew.affiliatedSchool?.name ?: "",
                    status = crew.status.name,
                    role = membership?.role?.name,
                    crewPin = if (membership?.role == CrewRole.CREW_CAPTAIN) crew.crewPin else null,
                    reservation_day = crew.reservationOpenDay,
                    reservation_time = crew.reservationOpenTime,
                    reservation_offset = crew.reservationOpenOffsetDays,
                    reservationOpenDay = crew.reservationOpenDay,
                    reservationOpenTime = crew.reservationOpenTime,
                    reservationOpenOffsetDays = crew.reservationOpenOffsetDays,
                    reservationPeriodLimitDays = crew.reservationPeriodLimitDays,
                    dailyCapacity = crew.dailyCapacity,
                    created_at = crew.createdAt,
                    updated_at = crew.updatedAt,
                    president_name = captainName,
                    member_count = memberCount,
                    profile_image_url = crew.profileImageUrl,
                    isCapacityLimited = java.lang.Boolean.TRUE == crew.capacityLimited,
                    kusbfAssociated = crew.isKusbfAssociated(),
                    seasonHouseActive = crew.isSeasonHouseActive(),
                    seasonHouseGuestEnabled = crew.seasonHouseGuestEnabled,
                    teachingEnabled = crew.teachingEnabled,
                    reservationWindowDays = crew.reservationWindowDays,
                    seasonHouseId = seasonHouseId,
                    seasonHouseName = seasonHouseName,
                    seasonHouseShared = seasonHouseShared,
                    schoolVerificationRequired = schoolVerificationEnforcementEnabled && !crew.verifiedSchoolAutoJoinEnabled && crew.isSchoolVerificationRequired(),
                    verifiedSchoolAutoJoinEnabled = crew.verifiedSchoolAutoJoinEnabled,
                    schoolVerificationEnforcementEnabled = schoolVerificationEnforcementEnabled,
                    configuredSchoolVerificationRequired = crew.isSchoolVerificationRequired(),
                    inviteLinkAutoJoinEnabled = crew.inviteLinkAutoJoinEnabled,
                    unmanaged = crew.unmanaged,
                    joinRequestsClosed = crew.joinRequestsClosed
                )
            }
        }
    }

    data class MemberView(
        val user_id: Long?,
        val user_code: String,
        val name: String,
        val student_id: String,
        val role: String
    ) {
        companion object {
            fun from(membership: CrewMembership, profile: AccountProfile?): MemberView {
                return MemberView(
                    user_id = membership.account.id,
                    user_code = membership.account.publicCode ?: "",
                    name = profile?.displayName ?: "",
                    student_id = profile?.studentNumber ?: "",
                    role = membership.role.name
                )
            }
        }
    }

    data class ApplicationView(
        val applicationId: Long?,
        val applicationCode: String,
        val userId: Long?,
        val userCode: String,
        val userName: String,
        val userType: String,
        val schoolName: String,
        val studentId: String,
        val universityVerificationStatus: String,
        val profileImageUrl: String?,
        val status: String,
        val created_at: LocalDateTime?
    ) {
        companion object {
            fun from(application: MembershipApplication, profile: AccountProfile?): ApplicationView {
                return ApplicationView(
                    applicationId = application.id,
                    applicationCode = application.publicCode ?: "",
                    userId = application.account.id,
                    userCode = application.account.publicCode ?: "",
                    userName = profile?.displayName ?: "",
                    userType = application.account.userType.name,
                    schoolName = profile?.school?.name ?: "",
                    studentId = profile?.studentNumber ?: "",
                    universityVerificationStatus = application.account.universityVerificationStatus.name,
                    profileImageUrl = null,
                    status = application.status.name,
                    created_at = application.createdAt
                )
            }
        }
    }

    data class MyApplicationView(
        val application_id: Long?,
        val application_code: String,
        val crew_id: Long?,
        val crew_code: String,
        val crew_name: String,
        val status: String,
        val created_at: LocalDateTime?,
        val processed_at: LocalDateTime?
    ) {
        companion object {
            fun from(application: MembershipApplication): MyApplicationView {
                return MyApplicationView(
                    application_id = application.id,
                    application_code = application.publicCode ?: "",
                    crew_id = application.crew.id,
                    crew_code = application.crew.publicCode ?: "",
                    crew_name = application.crew.name,
                    status = application.status.name,
                    created_at = application.createdAt,
                    processed_at = application.processedAt
                )
            }
        }
    }

    data class CrewDiscoveryView(
        val crewId: Long?,
        val crewCode: String,
        val crewName: String,
        val schoolId: Long?,
        val schoolName: String?,
        val memberCount: Long,
        val profileImageUrl: String?,
        val schoolVerificationRequired: Boolean,
        val verifiedSchoolAutoJoinEnabled: Boolean,
        val schoolVerificationEnforcementEnabled: Boolean = false,
        val configuredSchoolVerificationRequired: Boolean = schoolVerificationRequired,
        val unmanaged: Boolean = false,
        val joinRequestsClosed: Boolean = false
    ) {
        companion object {
            fun from(crew: CoreCrew, memberCount: Long, schoolVerificationEnforcementEnabled: Boolean = false): CrewDiscoveryView {
                return CrewDiscoveryView(
                    crewId = crew.id,
                    crewCode = crew.publicCode ?: "",
                    crewName = crew.name,
                    schoolId = crew.affiliatedSchool?.id,
                    schoolName = crew.affiliatedSchool?.name,
                    memberCount = memberCount,
                    profileImageUrl = crew.profileImageUrl,
                    schoolVerificationRequired = schoolVerificationEnforcementEnabled && !crew.verifiedSchoolAutoJoinEnabled && crew.isSchoolVerificationRequired(),
                    verifiedSchoolAutoJoinEnabled = crew.verifiedSchoolAutoJoinEnabled,
                    schoolVerificationEnforcementEnabled = schoolVerificationEnforcementEnabled,
                    configuredSchoolVerificationRequired = crew.isSchoolVerificationRequired(),
                    unmanaged = crew.unmanaged,
                    joinRequestsClosed = crew.joinRequestsClosed
                )
            }
        }
    }

    data class UsageView(
        val user_id: Long?,
        val name: String,
        val usage_count: Long,
        val profile_image_url: String?
    )

    data class CrewDayCount(
        val crew_id: Long,
        val short_name: String,
        val color: String,
        val count: Long
    )

    data class CalendarDayView(
        val date: LocalDate,
        val occupancy_status: String,
        val confirmed_count: Long = 0,
        val crew_counts: List<CrewDayCount> = emptyList()
    )

    data class CalendarReservationView(
        val date: LocalDate,
        val status: String,
        val reservation_id: Long?,
        val reservation_code: String,
        val waiting_order: Int?,
        val teaching: Boolean
    ) {
        companion object {
            fun from(booking: ReservationBooking): CalendarReservationView {
                return CalendarReservationView(
                    date = booking.reservationDay.reservationDate,
                    status = booking.status.name.lowercase(Locale.ROOT),
                    reservation_id = booking.id,
                    reservation_code = booking.publicCode ?: "",
                    waiting_order = booking.waitlistPosition,
                    teaching = java.lang.Boolean.TRUE == booking.teachingRequested
                )
            }
        }
    }

    data class CalendarView(
        val calendar: List<CalendarDayView>,
        val my_reservations: List<CalendarReservationView>,
        val season_house_id: Long? = null,
        val season_house_name: String? = null,
        val shared: Boolean = false,
        val capacity: Int? = null
    )

    data class MyCalendarView(
        val my_reservations: List<CalendarReservationView>,
        val usage_count: Long
    )
}
