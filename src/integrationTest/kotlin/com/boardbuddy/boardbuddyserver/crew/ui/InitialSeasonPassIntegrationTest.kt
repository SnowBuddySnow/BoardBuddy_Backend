package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerified
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.application.*
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
class InitialSeasonPassIntegrationTest {
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var members: CrewMembershipRepository
    @Autowired lateinit var applications: MembershipApplicationRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var passes: SeasonPassRepository
    @Autowired lateinit var service: CrewService
    @Autowired lateinit var invitations: CrewInvitationService
    @Autowired lateinit var initializer: InitialSeasonPassService
    @Autowired lateinit var tx: PlatformTransactionManager

    private fun account() = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
    private fun crew(auto: Boolean = false) = crews.saveAndFlush(CoreCrew(name = "Initial-${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
        inviteLinkAutoJoinEnabled = auto, dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "1234", crewPinHash = "fixture"))
    private fun captain(crew: CoreCrew): Account {
        val a = account(); members.saveAndFlush(CrewMembership(account = a, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now())); return a
    }
    private fun assertPass(account: Account, assignedBy: Long = account.id!!) {
        val membership = members.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE).orElseThrow()
        val pass = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!).single()
        assertThat(pass.name).isEqualTo("풀상주권")
        assertThat(pass.passType).isEqualTo(SeasonPassType.ALLOWANCE)
        assertThat(pass.totalNights).isNull()
        assertThat(pass.perNightFeeKrw).isZero()
        assertThat(pass.startsOn.monthValue).isEqualTo(10)
        assertThat(pass.endsOn.monthValue).isEqualTo(3)
        assertThat(pass.updatedBy).isEqualTo(assignedBy)
    }

    @Test fun immediateSearchAdmissionPersistsFullSeasonPassInJoinTransaction() {
        val c = crew(true); val user = account()
        assertThat(service.apply(user.id!!, c.id!!).status).isEqualTo(CrewService.JoinStatus.JOINED)
        assertPass(user)
    }

    @Test fun invitationAdmissionIsIdempotentAndExistingPaygPassSurvivesReplay() {
        val c = crew(true); val captain = captain(c); val user = account()
        val token = invitations.create(captain.id!!, c.id!!, 24, 10).token
        assertThat(invitations.accept(user.id!!, token).status).isEqualTo("JOINED")
        assertPass(user)
        val membership = members.findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE).orElseThrow()
        val pass = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!).single()
        pass.name = "방문형 이용권"; pass.passType = SeasonPassType.PAYG; passes.saveAndFlush(pass)
        assertThat(invitations.accept(user.id!!, token).status).isEqualTo("JOINED")
        TransactionTemplate(tx).executeWithoutResult { initializer.assign(membership, captain.id!!) }
        val retained = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!).single()
        assertThat(retained.id).isEqualTo(pass.id)
        assertThat(retained.name).isEqualTo("방문형 이용권")
        assertThat(retained.passType).isEqualTo(SeasonPassType.PAYG)
    }

    @Test fun pendingAndRejectedApplicationsReceiveNothingButApprovalGetsFullSeasonPass() {
        val c = crew(); val captain = captain(c); val accepted = account(); val rejected = account()
        listOf(accepted, rejected).forEach { user ->
            assertThat(service.apply(user.id!!, c.id!!).status).isEqualTo(CrewService.JoinStatus.PENDING)
            assertThat(members.findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)).isEmpty()
        }
        service.processApplication(captain.id!!, c.id!!, applications.findAllByAccountOrderByCreatedAtDesc(accepted).single().id!!, true)
        service.processApplication(captain.id!!, c.id!!, applications.findAllByAccountOrderByCreatedAtDesc(rejected).single().id!!, false)
        assertPass(accepted, captain.id!!)
        assertThat(members.findByAccountAndStatus(rejected, CrewMembershipStatus.ACTIVE)).isEmpty()
    }

    @Test fun schoolVerificationCompletionAssignsTheSameDefault() {
        val school = schools.saveAndFlush(School(name = "School-${UUID.randomUUID()}"))
        val c = crew().apply { affiliatedSchool = school; verifiedSchoolAutoJoinEnabled = true }; crews.saveAndFlush(c)
        val user = account().apply { userType = AccountType.KUSBF }; accounts.saveAndFlush(user)
        profiles.saveAndFlush(AccountProfile(account = user, displayName = "Synthetic", school = school, gender = ProfileGender.FEMALE))
        assertThat(service.apply(user.id!!, c.id!!).status).isEqualTo(CrewService.JoinStatus.PENDING)
        accounts.saveAndFlush(accounts.findById(user.id!!).orElseThrow().apply { markUniversityVerified() })
        service.approveAfterSchoolVerification(SchoolEmailVerified(user.id!!))
        service.approveAfterSchoolVerification(SchoolEmailVerified(user.id!!))
        assertPass(user)
    }

    companion object {
        private val mysql = IntegrationMySql("initial_season_pass")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
