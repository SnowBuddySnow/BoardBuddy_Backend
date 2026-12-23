package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

@Service
class CrewAdminService(
    private val accountRepository: AccountRepository,
    private val profileRepository: AccountProfileRepository,
    private val schoolRepository: SchoolRepository,
    private val crewRepository: CoreCrewRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val schoolManagementDeveloperAccess: SchoolManagementDeveloperAccess,
    private val initialPasses: InitialSeasonPassService
) {

    @Transactional(readOnly = true)
    fun getAdminData(accountId: Long, mineOnly: Boolean): AdminCrewData {
        val account = requireAccount(accountId)
        val developerAccess = schoolManagementDeveloperAccess.isDeveloper(accountId)
        val visibleCrews = if (developerAccess && !mineOnly) {
            crewRepository.findAll()
        } else {
            crewRepository.findAllByRequestedBy(account)
        }
        val requesterIds = visibleCrews.mapNotNull { it.requestedBy?.id }.distinct()
        val requesterDetails = profileRepository.findAllById(requesterIds).associate { profile ->
            profile.accountId!! to toRequesterDetails(profile)
        }
        val schoolList = if (developerAccess) schoolRepository.findAllByActiveTrue() else listOf()
        return AdminCrewData(
            crews = visibleCrews.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            schools = schoolList.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            developerAccess = developerAccess,
            requesterDetails = requesterDetails
        )
    }

    @Transactional(readOnly = true)
    fun requesterDetails(crew: CoreCrew): RequesterDetails? {
        val requestedById = crew.requestedBy?.id ?: return null
        return profileRepository.findById(requestedById)
            .map { toRequesterDetails(it) }
            .orElse(null)
    }

    @Transactional
    fun create(accountId: Long, command: CreateCrewCommand): CoreCrew {
        // Share the account lock with crew joining so creation cannot race another membership.
        val requester = accountRepository.findForCrewJoin(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        if (!requester.isActive()) {
            throw ForbiddenException("An active account is required to create a crew")
        }
        if (membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE).isPresent) {
            throw IllegalStateException("An account with an active crew cannot create another crew")
        }
        if (crewRepository.existsByRequestedByAndApprovalStatus(requester, CrewApprovalStatus.PENDING)) {
            throw IllegalStateException("A pending crew creation request already exists")
        }

        val name = (command.name ?: "").trim()
        if (crewRepository.existsByUnmanagedTrueAndNameIgnoreCase(name) ||
            crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
                name,
                CrewApprovalStatus.REJECTED
            )
        ) {
            throw IllegalStateException("같은 이름의 크루가 이미 있어요. 기존 크루에 가입하거나 다른 이름을 써 주세요.")
        }

        val crew = register(name, requester, null, command.profileImageUrl)
        val joinedMembership = CrewMembership(
            account = requester,
            crew = crew,
            role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.now()
        ).apply { updateManagerAccess(true) }
        membershipRepository.save(joinedMembership)
        initialPasses.assign(joinedMembership, accountId)
        return crew
    }

    data class DirectoryEntry(val name: String, val schoolId: Long?)

    @Transactional
    fun registerUnmanaged(accountId: Long, entries: List<DirectoryEntry>): List<CoreCrew> {
        requireDeveloper(accountId)
        return entries.mapNotNull { entry ->
            val name = entry.name.trim()
            val school = entry.schoolId?.let {
                schoolRepository.findByIdAndActiveTrue(it)
                    .orElseThrow { ResourceNotFoundException("Active school not found") }
            }
            // Never replace an existing crew or silently affiliate an unlinked namesake.
            val exists = if (school == null) crewRepository.existsByNameIgnoreCase(name)
            else crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, name) ||
                crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(null, name)
            if (exists) null else register(name, null, school, null)
        }
    }

    private fun register(name: String, requester: Account?, school: School?, image: String?): CoreCrew {
        val pin = CrewPinGenerator.generate()
        return crewRepository.save(
            CoreCrew(
                name = name,
                affiliatedSchool = school,
                unmanaged = requester == null,
                status = CrewStatus.ACTIVE,
                approvalStatus = CrewApprovalStatus.APPROVED,
                requestedBy = requester,
                seasonHouseActive = false,
                // New crews start on a weekly opening rather than always-open booking; captains can switch.
                reservationOpenDay = DayOfWeek.WEDNESDAY,
                reservationOpenTime = LocalTime.of(20, 0),
                reservationOpenOffsetDays = null,
                dailyCapacity = 1,
                capacityLimited = false,
                reservationPeriodLimitDays = 0,
                crewPin = pin,
                crewPinHash = PIN_ENCODER.encode(pin)!!,
                profileImageUrl = blankToNull(image)
            )
        )
    }

    @Transactional
    fun review(reviewerAccountId: Long, crewId: Long, command: ReviewCrewCommand): CoreCrew {
        val reviewer = requireDeveloper(reviewerAccountId)
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }

        if (command.decision == CrewApprovalDecision.APPROVE) {
            val requester = crew.requestedBy
                ?: throw IllegalStateException("Crew request has no requester")
            if (!requester.isActive()) {
                throw IllegalStateException("Crew requester account is not active")
            }
            if (membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE).isPresent) {
                throw IllegalStateException("Crew requester already belongs to an active crew")
            }

            crew.approve(reviewer, LocalDateTime.now(), command.note)
            val joinedMembership = CrewMembership(
                account = requester,
                crew = crew,
                role = CrewRole.CREW_CAPTAIN,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now()
            ).apply { updateManagerAccess(true) }
            membershipRepository.save(joinedMembership)
            initialPasses.assign(joinedMembership, reviewerAccountId)
        } else {
            crew.reject(reviewer, LocalDateTime.now(), command.note)
        }
        return crew
    }

    @Transactional
    fun affiliateSchool(developerAccountId: Long, crewId: Long, schoolId: Long): CoreCrew {
        requireDeveloper(developerAccountId)
        val crew = crewRepository.findById(crewId)
            .orElseThrow { ResourceNotFoundException("Crew not found") }
        val school = schoolRepository.findByIdAndActiveTrue(schoolId)
            .orElseThrow { ResourceNotFoundException("Active school not found") }

        if (crew.affiliatedSchool != null && crew.affiliatedSchool?.id == schoolId) {
            return crew
        }
        if (crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, crew.name)) {
            throw IllegalStateException("선택한 학교에 같은 이름의 크루가 이미 있어요.")
        }

        crew.affiliateWith(school)
        return crew
    }

    private fun requireAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
    }

    private fun requireDeveloper(accountId: Long): Account {
        val account = requireAccount(accountId)
        if (!schoolManagementDeveloperAccess.isDeveloper(accountId)) {
            throw ForbiddenException("Developer account access is required")
        }
        return account
    }

    private fun blankToNull(value: String?): String? {
        return if (value.isNullOrBlank()) null else value.trim()
    }

    companion object {
        private val PIN_ENCODER = BCryptPasswordEncoder()

        private fun toRequesterDetails(profile: AccountProfile): RequesterDetails {
            val school = profile.school
            return RequesterDetails(
                name = maskName(profile.displayName),
                schoolId = school?.id,
                schoolName = school?.name
            )
        }

        fun maskName(name: String?): String? {
            if (name.isNullOrBlank()) return null
            val characters = name.trim().codePoints().toArray()
            if (characters.size == 1) return "*"
            val first = String(characters, 0, 1)
            if (characters.size == 2) return "$first*"
            val last = String(characters, characters.size - 1, 1)
            return first + "*".repeat(characters.size - 2) + last
        }
    }

    data class AdminCrewData(
        val crews: List<CoreCrew>,
        val schools: List<School>,
        val developerAccess: Boolean,
        val requesterDetails: Map<Long, RequesterDetails>
    )

    data class RequesterDetails(
        val name: String?,
        val schoolId: Long?,
        val schoolName: String?
    )

    data class CreateCrewCommand(
        val name: String,
        val profileImageUrl: String?
    )

    data class ReviewCrewCommand(
        val decision: CrewApprovalDecision,
        val note: String?
    )

    enum class CrewApprovalDecision {
        APPROVE,
        REJECT
    }
}
