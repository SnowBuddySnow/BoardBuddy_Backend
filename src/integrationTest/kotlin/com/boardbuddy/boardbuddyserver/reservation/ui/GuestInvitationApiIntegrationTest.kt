package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.assertj.core.api.Assertions.assertThat
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.support.concurrentRequests
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime

@SpringBootTest(properties = ["boardbuddy.feature-flags.environment=staging", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class GuestInvitationApiIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("guest_invitation_api")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var accountRepository: AccountRepository
    @Autowired private lateinit var profileRepository: AccountProfileRepository
    @Autowired private lateinit var crewRepository: CoreCrewRepository
    @Autowired private lateinit var membershipRepository: CrewMembershipRepository
    @Autowired private lateinit var organizerGroupRepository: EventOrganizerGroupRepository
    @Autowired private lateinit var organizers: EventOrganizerGroupMembershipRepository
    @Autowired private lateinit var eventRepository: EventRepository

    private fun createAccount(name: String): Account {
        val account = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        profileRepository.save(AccountProfile(account = account, displayName = name, gender = ProfileGender.MALE))
        return account
    }

    private fun bearer(account: Account): String = "Bearer ${jwtService.generateAccessToken(account.id)}"

    @Test
    fun memberCanCreateAndRegenerateSingleUseSeasonGuestInvitations() {
        val member = createAccount("Regular Member")
        val outsider = createAccount("Outsider")
        val crew = crewRepository.save(
            CoreCrew(
                name = "Single Use Crew",
                status = CrewStatus.ACTIVE,
                seasonHouseActive = true,
                dailyCapacity = 10,
                capacityLimited = true,
                reservationPeriodLimitDays = 30,
                crewPinHash = "hash",
                crewPin = "1234"
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew,
                account = member,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now().minusDays(3)
            )
        )

        // Non-member cannot create a season guest link for this crew.
        mockMvc.perform(
            post("/api/guest-invitations")
                .header("Authorization", bearer(outsider))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"targetType":"SEASON","crewId":${crew.id}}""")
        ).andExpect(status().isForbidden)

        // Regular crew member creates link #1 for guest 1.
        val firstCreate = mockMvc.perform(
            post("/api/guest-invitations")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"targetType":"SEASON","crewId":${crew.id}}""")
        )
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.invitation.status").value("AVAILABLE"))
            .andReturn()
        val token1 = objectMapper.readTree(firstCreate.response.contentAsString).path("data").path("token").stringValue()
        assertThat(token1).hasSize(43)

        // Regenerate link #2 for guest 2 (link #1 remains valid until used).
        val secondCreate = mockMvc.perform(
            post("/api/guest-invitations")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"targetType":"SEASON","crewId":${crew.id}}""")
        )
            .andExpect(status().isOk)
            .andReturn()
        val token2 = objectMapper.readTree(secondCreate.response.contentAsString).path("data").path("token").stringValue()
        val invitation2Id = objectMapper.readTree(secondCreate.response.contentAsString).path("data").path("invitation").path("id").stringValue()
        assertThat(token2).isNotEqualTo(token1)

        // Outsider redeeming link #1 is denied without consuming it.
        mockMvc.perform(
            post("/api/guest-invitations/redeem")
                .header("Authorization", bearer(outsider))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token":"$token1"}""")
        ).andExpect(status().isForbidden)

        mockMvc.perform(post("/api/guest-invitations/redeem")
            .header("Authorization", bearer(member)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"token":"$token1"}"""))
            .andExpect(status().isForbidden)

        // Member can revoke unused link #2; once revoked it cannot be redeemed.
        mockMvc.perform(
            delete("/api/guest-invitations/$invitation2Id")
                .header("Authorization", bearer(member))
        ).andExpect(status().isOk)

        mockMvc.perform(
            post("/api/guest-invitations/redeem")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token":"$token2"}""")
        ).andExpect(status().isNotFound)

        // Listing caller's invitations shows both USED and REVOKED records.
        mockMvc.perform(
            get("/api/guest-invitations")
                .param("targetType", "SEASON")
                .param("crewId", crew.id.toString())
                .header("Authorization", bearer(member))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(2))

        // Create a third link, then disable seasonHouseGuestEnabled -> blocks both new link creation and redemption without consuming.
        val thirdToken = objectMapper.readTree(
            mockMvc.perform(
                post("/api/guest-invitations")
                    .header("Authorization", bearer(member))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"targetType":"SEASON","crewId":${crew.id}}""")
            ).andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("token").stringValue()

        crew.seasonHouseGuestEnabled = false
        crewRepository.save(crew)

        mockMvc.perform(
            post("/api/guest-invitations")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"targetType":"SEASON","crewId":${crew.id}}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("시즌방 게스트 예약이 비활성화된 크루입니다."))

        mockMvc.perform(
            post("/api/guest-invitations/redeem")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token":"$thirdToken"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("시즌방 게스트 예약이 비활성화된 크루입니다."))

        // Re-enabling allows the unconsumed third link to be redeemed once.
        crew.seasonHouseGuestEnabled = true
        crewRepository.save(crew)

        mockMvc.perform(
            post("/api/guest-invitations/redeem")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token":"$thirdToken"}""")
        ).andExpect(status().isForbidden)
    }

    @Test
    fun eventGuestInvitationIsSingleUseAndRegenerable() {
        val inviter = createAccount("Event Inviter")
        val guestOne = createAccount("Event Guest 1")
        val guestTwo = createAccount("Event Guest 2")
        val organizerGroup = organizerGroupRepository.save(EventOrganizerGroup(name = "Summer Hosts"))
        val event = eventRepository.save(
            Event(
                title = "Summer Wakeboard",
                startsAt = LocalDateTime.now().plusDays(10),
                capacity = 20,
                status = EventStatus.OPEN,
                visibilityType = VisibilityType.PUBLIC,
                joinPolicy = JoinPolicy.INSTANT,
                createdByUserId = inviter.id!!,
                organizerGroup = organizerGroup
            )
        )

        fun createAs(actor: Account) = mockMvc.perform(
            post("/api/guest-invitations")
                .header("Authorization", bearer(actor))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"targetType":"EVENT","eventId":${event.id}}""")
        )
        createAs(guestOne).andExpect(status().isForbidden)
        createAs(inviter).andExpect(status().isForbidden) // creator alone is not a current manager
        val manager = createAccount("Event Manager")
        val crew = crewRepository.save(CoreCrew(name = "Host Crew", status = CrewStatus.ACTIVE, crewPin = "1234", crewPinHash = "hash"))
        fun certify(actor: Account) {
            membershipRepository.save(CrewMembership(crew = crew, account = actor, role = CrewRole.CREW_MANAGER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
            organizers.save(EventOrganizerGroupMembership(eventOrganizerGroup = organizerGroup, account = actor,
                crew = crew, role = EventOrganizerGroupRole.EVENT_GROUP_MANAGER))
        }
        certify(inviter)
        certify(manager)
        val link = objectMapper.readTree(createAs(inviter).andExpect(status().isOk).andReturn().response.contentAsString).path("data")
        val path = "/api/guest-invitations/${link.path("invitation").path("id").stringValue()}"
        mockMvc.perform(delete(path).header("Authorization", bearer(guestOne))).andExpect(status().isForbidden)
        mockMvc.perform(delete(path).header("Authorization", bearer(manager))).andExpect(status().isOk)

        fun token() = objectMapper.readTree(createAs(inviter).andExpect(status().isOk)
            .andReturn().response.contentAsString).path("data").path("token").stringValue()
        val firstToken = token()
        val secondToken = token()

        // Guest 1 redeems link #1 once.
        mockMvc.perform(
            post("/api/guest-invitations/redeem")
                .header("Authorization", bearer(guestOne))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token":"$firstToken"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.targetType").value("EVENT"))
            .andExpect(jsonPath("$.data.eventId").value(event.id))

        // Guest 2 cannot reuse link #1, but can redeem regenerated link #2.
        mockMvc.perform(
            post("/api/guest-invitations/redeem")
                .header("Authorization", bearer(guestTwo))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token":"$firstToken"}""")
        ).andExpect(status().isBadRequest)

        val responses = concurrentRequests(listOf(guestOne, guestTwo).map { guest ->
            {
                mockMvc.perform(
                    post("/api/guest-invitations/redeem")
                        .header("Authorization", bearer(guest))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""{"token":"$secondToken"}""")
                ).andReturn().response
            }
        })
        assertThat(responses.map { it.status }).containsExactlyInAnyOrder(200, 400)
        val redeemed = objectMapper.readTree(responses.single { it.status == 200 }.contentAsString)
        assertThat(redeemed.path("data").path("eventId").asLong()).isEqualTo(event.id)
        val rejection = objectMapper.readTree(responses.single { it.status == 400 }.contentAsString)
        assertThat(rejection.path("message").stringValue()).contains("이미 사용된 게스트 초대 링크입니다.")

        val staleToken = token()
        val appointment = organizers.findByEventOrganizerGroupIdAndAccountId(organizerGroup.id!!, inviter.id!!).orElseThrow()
        organizers.delete(appointment)
        mockMvc.perform(post("/api/guest-invitations/redeem")
            .header("Authorization", bearer(guestOne))
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"token":"$staleToken"}"""))
            .andExpect(status().isForbidden)
    }
}
