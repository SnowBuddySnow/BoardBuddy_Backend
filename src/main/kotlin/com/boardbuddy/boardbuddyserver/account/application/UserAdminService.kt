package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import org.springframework.data.domain.PageRequest
import org.springframework.dao.DataIntegrityViolationException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.util.LinkedHashMap
import java.util.Objects
import java.util.Optional

@Service
class UserAdminService(
    private val accountRepository: AccountRepository,
    private val profileRepository: AccountProfileRepository,
    private val membershipRepository: CrewMembershipRepository,
    private val eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository,
    private val developerAccess: SchoolManagementDeveloperAccess,
    private val schoolRepository: SchoolRepository,
    private val applicationRepository: MembershipApplicationRepository,
    private val clock: Clock
) {

    @Transactional(readOnly = true)
    fun search(developerAccountId: Long, query: String?, requestedLimit: Int?): List<UserAdminSummary> {
        requireDeveloper(developerAccountId)

        val normalizedQuery = query?.trim() ?: ""
        val limit = requestedLimit?.let { Math.max(1, Math.min(it, MAX_LIMIT)) } ?: DEFAULT_LIMIT
        val matches = LinkedHashMap<Long, Account>()

        parseAccountId(normalizedQuery)
            .flatMap { accountRepository.findById(it) }
            .ifPresent { account -> matches[account.id!!] = account }

        accountRepository.searchForAdministration(normalizedQuery, PageRequest.of(0, limit)).forEach { account ->
            matches.putIfAbsent(account.id!!, account)
        }

        val accounts = matches.values.take(limit)
        val profiles = profileRepository.findByAccountIdIn(accounts.mapNotNull { it.id })
            .associateBy { it.accountId!! }
        val memberships = membershipsByAccount(accounts)
        val eventManagerCrews = eventManagerCrewsByAccount(accounts)
        val applications = if (accounts.isEmpty()) emptyMap() else
            applicationRepository.findAllByAccountIdInOrderByCreatedAtDescIdDesc(accounts.mapNotNull { it.id })
                .groupBy { it.account.id!! }

        return accounts.map { account ->
            UserAdminSummary.from(
                account,
                profiles[account.id!!],
                memberships.getOrDefault(account.id!!, listOf()),
                eventManagerCrews.getOrDefault(account.id!!, setOf()),
                applications.getOrDefault(account.id!!, emptyList())
            )
        }
    }

    @Transactional
    fun convertToStudent(
        developerAccountId: Long,
        targetAccountId: Long,
        displayName: String,
        schoolId: Long,
        studentNumber: String
    ): UserAdminSummary {
        requireDeveloper(developerAccountId)
        val target = accountRepository.findById(targetAccountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        check(target.isActive()) { "활성 계정만 학생으로 변경할 수 있습니다." }
        check(target.userType != AccountType.KUSBF) { "이미 학생으로 등록된 계정입니다." }
        val realName = displayName.trim()
        val normalizedStudentNumber = studentNumber.trim()
        require(realName.length in 1..50) { "실명은 1~50자로 입력해 주세요." }
        require(normalizedStudentNumber.length in 1..30) { "학번은 1~30자로 입력해 주세요." }
        val school = schoolRepository.findByIdAndActiveTrue(schoolId)
            .orElseThrow { IllegalArgumentException("활성화된 학교를 선택해 주세요.") }
        val profile = profileRepository.findByAccount(target)
            .orElseThrow { IllegalStateException("가입 프로필이 없는 계정입니다.") }
        require(!profileRepository.existsBySchoolIdAndStudentNumber(schoolId, normalizedStudentNumber)) {
            "이미 등록된 학교와 학번입니다."
        }

        profile.confirmStudentIdentity(realName, school, normalizedStudentNumber)
        target.userType = AccountType.KUSBF
        target.clearUniversityVerification()
        try {
            // The unique constraint also protects against simultaneous conversions of the same student.
            profileRepository.saveAndFlush(profile)
        } catch (ex: DataIntegrityViolationException) {
            throw IllegalArgumentException("이미 등록된 학교와 학번입니다.", ex)
        }
        return summary(target)
    }

    @Transactional
    fun updatePlatformAdmin(developerAccountId: Long, targetAccountId: Long, platformAdmin: Boolean): UserAdminSummary {
        requireDeveloper(developerAccountId)
        val target = accountRepository.findById(targetAccountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        if (platformAdmin && !target.isActive()) {
            throw IllegalStateException("Only active accounts can be promoted to platform admin")
        }

        target.isPlatformAdmin = platformAdmin
        return summary(target)
    }

    @Transactional
    fun updateCrewRole(
        developerAccountId: Long,
        targetAccountId: Long,
        crewId: Long,
        role: CrewRole
    ): UserAdminSummary {
        requireDeveloper(developerAccountId)
        val target = accountRepository.findById(targetAccountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val membership = activeMembership(targetAccountId, crewId)

        if (membership.role == CrewRole.CREW_CAPTAIN && role != CrewRole.CREW_CAPTAIN) {
            throw IllegalStateException("Assign another crew captain to transfer the captain role")
        }

        if (role == CrewRole.CREW_CAPTAIN) {
            membershipRepository.findAllByCrewAndStatusAndRole(
                membership.crew,
                CrewMembershipStatus.ACTIVE,
                CrewRole.CREW_CAPTAIN
            ).stream()
                .filter { currentCaptain -> !Objects.equals(currentCaptain.id, membership.id) }
                .forEach { currentCaptain ->
                    currentCaptain.changeRole(
                        if (currentCaptain.hasManagerAccess()) CrewRole.CREW_MANAGER else CrewRole.CREW_MEMBER
                    )
                }
        }

        membership.changeRole(role)
        if (role == CrewRole.CREW_MANAGER) {
            membership.updateManagerAccess(true)
        } else if (role == CrewRole.CREW_MEMBER) {
            membership.updateManagerAccess(false)
        }
        return summary(target)
    }

    @Transactional
    fun updateCrewManager(
        developerAccountId: Long,
        targetAccountId: Long,
        crewId: Long,
        crewManager: Boolean
    ): UserAdminSummary {
        requireDeveloper(developerAccountId)
        val target = accountRepository.findById(targetAccountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val membership = activeMembership(targetAccountId, crewId)

        membership.updateManagerAccess(crewManager)
        if (membership.role != CrewRole.CREW_CAPTAIN) {
            membership.changeRole(if (crewManager) CrewRole.CREW_MANAGER else CrewRole.CREW_MEMBER)
        }
        return summary(target)
    }

    @Transactional
    fun updateEventManager(
        developerAccountId: Long,
        targetAccountId: Long,
        crewId: Long,
        eventManager: Boolean
    ): UserAdminSummary {
        requireDeveloper(developerAccountId)
        val developer = accountRepository.findById(developerAccountId)
            .orElseThrow { ResourceNotFoundException("Developer account not found") }
        val target = accountRepository.findById(targetAccountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        val membership = activeMembership(targetAccountId, crewId)

        val assignment = eventManagerAssignmentRepository.findByCrewAndAccount(membership.crew, target)
        if (eventManager) {
            if (assignment.isEmpty) {
                eventManagerAssignmentRepository.save(
                    CrewEventManagerAssignment(
                        crew = membership.crew,
                        account = target,
                        grantedByAccount = developer
                    )
                )
            }
        } else {
            assignment.ifPresent { eventManagerAssignmentRepository.delete(it) }
        }
        return summary(target)
    }

    /** Explicit developer override of crew-manager and school-verification approval only. */
    @Transactional
    fun approveCrewApplication(
        developerAccountId: Long,
        targetAccountId: Long,
        applicationId: Long
    ): UserAdminSummary {
        requireDeveloper(developerAccountId)
        // Use the same account lock as all other crew-join paths to preserve one active crew.
        val target = accountRepository.findForCrewJoin(targetAccountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        check(target.isActive()) { "활성 계정의 가입 신청만 승인할 수 있습니다." }
        val application = applicationRepository.findForProcessing(applicationId, target)
            .orElseThrow { ResourceNotFoundException("Crew application not found") }
        check(application.status == MembershipApplicationStatus.PENDING) { "승인 대기 중인 신청만 승인할 수 있습니다." }
        check(application.crew.isActive() && application.crew.approvalStatus == CrewApprovalStatus.APPROVED) {
            "운영 중인 승인된 크루에만 가입할 수 있습니다."
        }
        check(membershipRepository.findForCrewJoin(target, CrewMembershipStatus.ACTIVE).isEmpty) {
            "이미 가입된 크루가 있는 회원입니다."
        }
        val now = LocalDateTime.now(clock)
        membershipRepository.save(
            CrewMembership(
                account = target,
                crew = application.crew,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = now
            )
        )
        application.approveByDeveloper(now)
        logger.info("Developer crew approval: developerAccountId={}, targetAccountId={}, applicationId={}, crewId={}",
            developerAccountId, targetAccountId, applicationId, application.crew.id)
        return summary(target)
    }

    private fun requireDeveloper(accountId: Long) {
        if (!developerAccess.isDeveloper(accountId)) {
            throw ForbiddenException("Developer access is required")
        }
    }

    private fun parseAccountId(value: String): Optional<Long> {
        if (value.isBlank() || !value.all { it.isDigit() }) {
            return Optional.empty()
        }
        return try {
            Optional.of(value.toLong())
        } catch (ignored: NumberFormatException) {
            Optional.empty()
        }
    }

    private fun summary(account: Account): UserAdminSummary {
        val profile = profileRepository.findByAccount(account).orElse(null)
        val memberships = membershipRepository.findAllByAccountIdAndStatus(
            account.id!!,
            CrewMembershipStatus.ACTIVE
        )
        val eventManagerCrewIds = eventManagerAssignmentRepository.findByAccountId(account.id!!)
            .mapNotNull { it.crew.id }
            .toSet()
        val applications = applicationRepository.findAllByAccountIdInOrderByCreatedAtDescIdDesc(listOf(account.id!!))
        return UserAdminSummary.from(account, profile, memberships, eventManagerCrewIds, applications)
    }

    private fun activeMembership(accountId: Long, crewId: Long): CrewMembership {
        return membershipRepository.findAllByAccountIdAndStatus(
            accountId,
            CrewMembershipStatus.ACTIVE
        ).firstOrNull { it.crew.id == crewId }
            ?: throw ResourceNotFoundException("Active crew membership not found")
    }

    private fun membershipsByAccount(accounts: List<Account>): Map<Long, List<CrewMembership>> {
        if (accounts.isEmpty()) {
            return mapOf()
        }
        return membershipRepository.findAllByAccountIdInAndStatus(
            accounts.mapNotNull { it.id },
            CrewMembershipStatus.ACTIVE
        ).groupBy { it.account.id!! }
    }

    private fun eventManagerCrewsByAccount(accounts: List<Account>): Map<Long, Set<Long>> {
        if (accounts.isEmpty()) {
            return mapOf()
        }
        val assignments = eventManagerAssignmentRepository.findByAccountIdIn(
            accounts.mapNotNull { it.id }
        )
        val map = mutableMapOf<Long, MutableSet<Long>>()
        for (assignment in assignments) {
            val accountId = assignment.account.id ?: continue
            val crewId = assignment.crew.id ?: continue
            map.computeIfAbsent(accountId) { mutableSetOf() }.add(crewId)
        }
        return map
    }

    data class UserAdminSummary(
        val accountId: Long?,
        val userCode: String,
        val name: String,
        val accountStatus: AccountStatus,
        val userType: AccountType,
        val universityVerificationStatus: UniversityVerificationStatus,
        val isPlatformAdmin: Boolean,
        val createdAt: LocalDateTime?,
        val crewMemberships: List<CrewMembershipSummary>,
        val crewApplications: List<CrewApplicationSummary>
    ) {
        companion object {
            fun from(
                account: Account,
                profile: AccountProfile?,
                memberships: List<CrewMembership>,
                eventManagerCrewIds: Set<Long>,
                applications: List<MembershipApplication>
            ): UserAdminSummary {
                return UserAdminSummary(
                    account.id,
                    account.publicCode ?: "",
                    profile?.displayName ?: "",
                    account.status,
                    account.userType,
                    account.universityVerificationStatus,
                    account.isPlatformAdmin,
                    account.createdAt,
                    memberships.map { membership ->
                        CrewMembershipSummary.from(
                            membership,
                            eventManagerCrewIds.contains(membership.crew.id)
                        )
                    },
                    applications.map { CrewApplicationSummary.from(it) }
                )
            }
        }
    }

    data class CrewApplicationSummary(
        val applicationId: Long?,
        val crewId: Long?,
        val crewCode: String,
        val crewName: String,
        val status: MembershipApplicationStatus,
        val createdAt: LocalDateTime?,
        val processedAt: LocalDateTime?,
        val crewJoinable: Boolean
    ) {
        companion object {
            fun from(application: MembershipApplication) = CrewApplicationSummary(
                application.id,
                application.crew.id,
                application.crew.publicCode ?: "",
                application.crew.name,
                application.status,
                application.createdAt,
                application.processedAt,
                application.crew.isActive() && application.crew.approvalStatus == CrewApprovalStatus.APPROVED
            )
        }
    }

    data class CrewMembershipSummary(
        val crewId: Long?,
        val crewCode: String,
        val crewName: String,
        val role: CrewRole,
        val isCrewManager: Boolean,
        val isEventManager: Boolean
    ) {
        companion object {
            fun from(membership: CrewMembership, eventManager: Boolean): CrewMembershipSummary {
                return CrewMembershipSummary(
                    membership.crew.id,
                    membership.crew.publicCode ?: "",
                    membership.crew.name,
                    membership.role,
                    membership.hasManagerAccess(),
                    eventManager || membership.role == CrewRole.CREW_CAPTAIN
                )
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(UserAdminService::class.java)
        private const val DEFAULT_LIMIT = 25
        private const val MAX_LIMIT = 50
    }
}
