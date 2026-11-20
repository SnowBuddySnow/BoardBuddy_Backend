package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInviteLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class OrganizerGroupInviteLinkServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var crewMembershipRepository: CrewMembershipRepository
    @Mock lateinit var eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository
    @Mock lateinit var membershipRepository: EventOrganizerGroupMembershipRepository
    @Mock lateinit var groupCrewRepository: EventOrganizerGroupCrewRepository
    @Mock lateinit var inviteLinkRepository: EventOrganizerGroupInviteLinkRepository
    @Mock lateinit var organizerGroupService: OrganizerGroupService

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC)
    private val now = LocalDateTime.now(fixedClock)
    private lateinit var service: OrganizerGroupInviteLinkService

    @BeforeEach
    fun setUp() {
        service = OrganizerGroupInviteLinkService(
            fixedClock,
            accountRepository,
            crewMembershipRepository,
            eventManagerAssignmentRepository,
            membershipRepository,
            groupCrewRepository,
            inviteLinkRepository,
            organizerGroupService
        )
    }

    private fun hash(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return HexFormat.of().formatHex(digest.digest(token.toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun createValidatesConfigurationAndHashesRawToken() {
        val owner = Account(id = 1L, status = AccountStatus.ACTIVE)
        val group = EventOrganizerGroup(id = 10L, name = "Union")
        whenever(accountRepository.findById(1L)).thenReturn(Optional.of(owner))
        whenever(organizerGroupService.requireInviteLinkManagement(1L, 10L)).thenReturn(group)
        whenever(inviteLinkRepository.save(any())).thenAnswer { it.getArgument<EventOrganizerGroupInviteLink>(0) }

        assertThatThrownBy {
            service.create(1L, 10L, EventOrganizerGroupRole.EVENT_GROUP_OWNER, OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY, 24, 5)
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            service.create(1L, 10L, EventOrganizerGroupRole.EVENT_GROUP_MANAGER, OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY, 0, 5)
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            service.create(1L, 10L, EventOrganizerGroupRole.EVENT_GROUP_MANAGER, OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY, 24, 101)
        }.isInstanceOf(IllegalArgumentException::class.java)

        val created = service.create(
            1L,
            10L,
            EventOrganizerGroupRole.EVENT_GROUP_MANAGER,
            OrganizerInviteEligibilityPolicy.CREW_LEADERS_OR_EVENT_MANAGERS,
            48,
            10
        )

        assertThat(created.rawToken.length).isGreaterThanOrEqualTo(32)
        assertThat(created.link.tokenHash).isEqualTo(hash(created.rawToken))
        assertThat(created.link.expiresAt).isEqualTo(now.plusHours(48))
        assertThat(service.statusOf(created.link)).isEqualTo("ACTIVE")
    }

    @Test
    fun acceptEnforcesPolicyRecordsUseAndAddsCrewToGroup() {
        val rawToken = "valid-invite-token-with-sufficient-length-123456"
        val owner = Account(id = 1L, status = AccountStatus.ACTIVE)
        val manager = Account(id = 2L, status = AccountStatus.ACTIVE)
        val group = EventOrganizerGroup(id = 10L, name = "Union")
        val crew = CoreCrew(
            id = 20L,
            name = "Beta",
            status = CrewStatus.ACTIVE,
            dailyCapacity = 20,
            capacityLimited = true,
            reservationPeriodLimitDays = 14,
            crewPinHash = "hash",
            crewPin = "1234"
        )
        val managerCrewMembership = CrewMembership(
            id = 5L,
            crew = crew,
            account = manager,
            role = CrewRole.CREW_MANAGER,
            managerAccess = true,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = now.minusDays(3)
        )

        val assignedOnlyLink = EventOrganizerGroupInviteLink(
            id = 100L,
            eventOrganizerGroup = group,
            createdByAccount = owner,
            proposedRole = EventOrganizerGroupRole.EVENT_GROUP_MANAGER,
            eligibilityPolicy = OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY,
            tokenHash = hash(rawToken),
            expiresAt = now.plusHours(24),
            maxUses = 1
        )

        whenever(accountRepository.findById(2L)).thenReturn(Optional.of(manager))
        whenever(inviteLinkRepository.findByTokenHashForUpdate(hash(rawToken))).thenReturn(Optional.of(assignedOnlyLink))
        whenever(membershipRepository.existsByEventOrganizerGroupIdAndAccountId(10L, 2L)).thenReturn(false)
        whenever(crewMembershipRepository.findByAccountAndStatus(manager, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(managerCrewMembership))
        whenever(eventManagerAssignmentRepository.existsByCrewAndAccount(crew, manager)).thenReturn(false)

        assertThatThrownBy { service.accept(2L, rawToken) }
            .isInstanceOf(ForbiddenException::class.java)
            .hasMessageContaining("assigned event manager")

        assignedOnlyLink.eligibilityPolicy = OrganizerInviteEligibilityPolicy.CREW_LEADERS_OR_EVENT_MANAGERS
        whenever(membershipRepository.save(any())).thenAnswer { it.getArgument<EventOrganizerGroupMembership>(0) }
        whenever(groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(10L, 20L)).thenReturn(false)

        val membership = service.accept(2L, rawToken)

        assertThat(membership.account).isEqualTo(manager)
        assertThat(membership.role).isEqualTo(EventOrganizerGroupRole.EVENT_GROUP_MANAGER)
        assertThat(assignedOnlyLink.usedCount).isEqualTo(1)
        assertThat(service.statusOf(assignedOnlyLink)).isEqualTo("EXHAUSTED")
        verify(groupCrewRepository).save(any())
    }

    @Test
    fun previewRejectsShortMalformedTokenAndReportsStatusesAccurately() {
        val account = Account(id = 2L, status = AccountStatus.ACTIVE)
        val group = EventOrganizerGroup(id = 10L, name = "Union")
        whenever(accountRepository.findById(2L)).thenReturn(Optional.of(account))

        assertThatThrownBy { service.preview(2L, "too-short") }
            .isInstanceOf(ResourceNotFoundException::class.java)

        val revokedLink = EventOrganizerGroupInviteLink(
            id = 1L,
            eventOrganizerGroup = group,
            createdByAccount = account,
            proposedRole = EventOrganizerGroupRole.EVENT_GROUP_VIEWER,
            eligibilityPolicy = OrganizerInviteEligibilityPolicy.CREW_LEADERS_OR_EVENT_MANAGERS,
            tokenHash = "a".repeat(64),
            expiresAt = now.plusHours(10),
            revokedAt = now.minusMinutes(1)
        )
        val expiredLink = EventOrganizerGroupInviteLink(
            id = 2L,
            eventOrganizerGroup = group,
            createdByAccount = account,
            proposedRole = EventOrganizerGroupRole.EVENT_GROUP_VIEWER,
            eligibilityPolicy = OrganizerInviteEligibilityPolicy.CREW_LEADERS_OR_EVENT_MANAGERS,
            tokenHash = "b".repeat(64),
            expiresAt = now
        )

        assertThat(service.statusOf(revokedLink)).isEqualTo("REVOKED")
        assertThat(service.statusOf(expiredLink)).isEqualTo("EXPIRED")
    }
}
