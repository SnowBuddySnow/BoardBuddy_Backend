package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupService
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@AutoConfigureMockMvc
class EventPermissionIntegrationTest {

    companion object {
        private val KST = java.time.ZoneId.of("Asia/Seoul")
        private fun nowKst(): LocalDateTime = LocalDateTime.now(KST).withNano(0)

        private val mysql = IntegrationMySql("event_permission")

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) {
            mysql.register(registry)
        }

        private val SEQUENCE = AtomicInteger()

        private fun nextValue(): Int {
            return SEQUENCE.incrementAndGet()
        }
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var accountRepository: AccountRepository
    @Autowired private lateinit var accountProfileRepository: AccountProfileRepository
    @Autowired private lateinit var schoolRepository: SchoolRepository
    @Autowired private lateinit var crewRepository: CoreCrewRepository
    @Autowired private lateinit var crewMembershipRepository: CrewMembershipRepository
    @Autowired private lateinit var organizerGroupService: OrganizerGroupService
    @MockitoBean private lateinit var developerAccess: SchoolManagementDeveloperAccess
    @Autowired private lateinit var organizerGroupRepository: EventOrganizerGroupRepository
    @Autowired private lateinit var groupMembershipRepository: EventOrganizerGroupMembershipRepository
    @Autowired private lateinit var groupCrewRepository: EventOrganizerGroupCrewRepository
    @Autowired private lateinit var eventRepository: EventRepository
    @Autowired private lateinit var participantRepository: EventParticipantRepository
    @Autowired private lateinit var allowedCrewRepository: EventAllowedCrewRepository
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var transactionTemplate: TransactionTemplate

    private fun saveAccount(): Account {
        return transactionTemplate.execute {
            accountRepository.saveAndFlush(
                Account(status = AccountStatus.ACTIVE)
            )
        }!!
    }

    private fun savePlatformAdmin(): Account {
        return transactionTemplate.execute {
            accountRepository.saveAndFlush(
                Account(
                    status = AccountStatus.ACTIVE,
                    isPlatformAdmin = true
                )
            )
        }!!
    }

    private fun saveSchool(): School {
        return transactionTemplate.execute {
            schoolRepository.saveAndFlush(
                School(name = "School ${nextValue()}")
            )
        }!!
    }

    private fun saveProfiledAccount(school: School): Account {
        return transactionTemplate.execute {
            val account = accountRepository.saveAndFlush(
                Account(status = AccountStatus.ACTIVE)
            )
            val value = nextValue()
            accountProfileRepository.saveAndFlush(
                AccountProfile(
                    account = account,
                    displayName = "Member $value",
                    gender = ProfileGender.FEMALE,
                    school = schoolRepository.getReferenceById(school.id!!),
                    studentNumber = "ST-$value"
                )
            )
            account
        }!!
    }

    private fun saveCrew(school: School): CoreCrew {
        return transactionTemplate.execute {
            crewRepository.saveAndFlush(
                CoreCrew(
                    name = "Crew ${nextValue()}",
                    affiliatedSchool = school,
                    status = CrewStatus.ACTIVE,
                    dailyCapacity = 10,
                    capacityLimited = true,
                    reservationPeriodLimitDays = 7,
                    crewPin = "1234",
                    crewPinHash = "hash"
                )
            )
        }!!
    }

    private fun makeCrewAdmin(account: Account, crew: CoreCrew) = makeCrewRole(account, crew, CrewRole.CREW_MANAGER)

    private fun makeCrewMember(account: Account, crew: CoreCrew) = makeCrewRole(account, crew, CrewRole.CREW_MEMBER)

    private fun makeCrewRole(account: Account, crew: CoreCrew, role: CrewRole) {
        transactionTemplate.executeWithoutResult {
            crewMembershipRepository.saveAndFlush(
                CrewMembership(
                    account = account,
                    crew = crew,
                    role = role,
                    status = CrewMembershipStatus.ACTIVE,
                    joinedAt = nowKst()
                )
            )
        }
    }

    private fun saveOrganizerGroup(): EventOrganizerGroup {
        return transactionTemplate.execute {
            organizerGroupRepository.saveAndFlush(
                EventOrganizerGroup(name = "Group ${nextValue()}")
            )
        }!!
    }

    private fun addGroupMembership(group: EventOrganizerGroup, account: Account, role: EventOrganizerGroupRole) {
        transactionTemplate.executeWithoutResult {
            val crewMembership = crewMembershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElse(null)
            groupMembershipRepository.saveAndFlush(
                EventOrganizerGroupMembership(
                    eventOrganizerGroup = group,
                    account = account,
                    crew = crewMembership?.crew,
                    role = role
                )
            )
            if (crewMembership != null && !groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(
                    group.id!!, crewMembership.crew.id!!
                )
            ) {
                groupCrewRepository.saveAndFlush(
                    EventOrganizerGroupCrew(
                        eventOrganizerGroup = group,
                        crew = crewMembership.crew
                    )
                )
            }
        }
    }

    private fun saveEvent(
        creator: Account,
        group: EventOrganizerGroup,
        visibility: VisibilityType,
        joinPolicy: JoinPolicy,
        status: EventStatus,
        kusbfAssociated: Boolean = false,
        crewMemberLimit: Int? = null,
        applicationStartsAt: LocalDateTime? = null
    ): Event {
        return transactionTemplate.execute {
            eventRepository.saveAndFlush(
                Event(
                    title = "Event ${nextValue()}",
                    applicationStartsAt = applicationStartsAt,
                    startsAt = nowKst().plusDays(1).withNano(0),
                    capacity = 10,
                    crewMemberLimit = crewMemberLimit,
                    kusbfAssociated = kusbfAssociated,
                    status = status,
                    visibilityType = visibility,
                    joinPolicy = joinPolicy,
                    createdByUserId = creator.id!!,
                    organizerGroup = group
                )
            )
        }!!
    }

    private fun allowCrewForEvent(event: Event, crew: CoreCrew) {
        transactionTemplate.executeWithoutResult {
            allowedCrewRepository.saveAndFlush(
                EventAllowedCrew(
                    event = event,
                    crew = crew
                )
            )
        }
    }

    private fun bearer(account: Account): String {
        return "Bearer ${jwtService.generateAccessToken(account.id!!)}"
    }

    @Test
    fun allCurrentManagersCanManageTheCrewHostedEventAfterTheInvitedCrewAccepts() {
        val hostSchool = saveSchool()
        val partnerSchool = saveSchool()
        val host = saveCrew(hostSchool)
        val partner = saveCrew(partnerSchool)
        val hostManager = saveProfiledAccount(hostSchool)
        val hostColleague = saveProfiledAccount(hostSchool)
        val partnerManager = saveProfiledAccount(partnerSchool)
        val partnerColleague = saveProfiledAccount(partnerSchool)
        val partnerMember = saveProfiledAccount(partnerSchool)
        makeCrewAdmin(hostManager, host)
        makeCrewRole(hostColleague, host, CrewRole.CREW_CAPTAIN)
        makeCrewAdmin(partnerManager, partner)
        makeCrewAdmin(partnerColleague, partner)
        makeCrewMember(partnerMember, partner)

        val draft = objectMapper.writeValueAsString(mapOf(
            "event" to mapOf("title" to "Crew collaboration", "startsAt" to nowKst().plusDays(1).toString(),
                "capacity" to 15, "visibilityType" to "CREW_LIMITED", "joinPolicy" to "INSTANT", "hostCrewId" to host.id),
            "consents" to mapOf("items" to emptyList<Any>()), "refundPolicy" to null
        ))
        mockMvc.perform(post("/api/dashboard/events/configurations").header("Authorization", bearer(partnerManager))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isForbidden)
        val created = mockMvc.perform(post("/api/dashboard/events/configurations").header("Authorization", bearer(hostManager))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.hostCrewId").value(host.id!!.toInt())).andReturn()
        val eventId = objectMapper.readTree(created.response.contentAsString).path("data").path("id").asLong()
        val console = "/api/dashboard/events/$eventId"
        val groupizePath = "$console/groupize"
        fun groupizeToken(response: String): String =
            objectMapper.readTree(response).path("data").path("revisionToken").asString()
        val initial = mockMvc.perform(get(groupizePath).header("Authorization", bearer(hostManager)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val configured = mockMvc.perform(put("$groupizePath/configuration").header("Authorization", bearer(hostManager))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(mapOf("revisionToken" to groupizeToken(initial)))))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val children = mockMvc.perform(post("$groupizePath/children").header("Authorization", bearer(hostManager))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(mapOf("revisionToken" to groupizeToken(configured),
                "children" to listOf(mapOf("title" to "Crew collaboration session"))))))
            .andExpect(status().isOk).andExpect(jsonPath("$.code").value(201))
            .andReturn().response.contentAsString
        val childId = objectMapper.readTree(children).path("data").path("children").path(0).path("id").asLong()
        val invitePath = "$console/crew-invitations"
        val payload = objectMapper.writeValueAsString(mapOf("crewId" to partner.id))
        val invitation = mockMvc.perform(post(invitePath).header("Authorization", bearer(hostColleague))
            .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("PENDING")).andReturn()
        val invitationId = objectMapper.readTree(invitation.response.contentAsString).path("data").path("id").asLong()
        mockMvc.perform(post(invitePath).header("Authorization", bearer(hostManager))
            .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.id").value(invitationId.toInt()))

        mockMvc.perform(get(console).header("Authorization", bearer(partnerManager))).andExpect(status().isForbidden)
        mockMvc.perform(get("/api/events/$eventId").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isNotFound)
        val incoming = "/api/dashboard/event-crew-invitations/incoming"
        mockMvc.perform(get("/api/events/$childId").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isNotFound)
        mockMvc.perform(get(incoming).header("Authorization", bearer(partnerColleague))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[*].id", hasItem(invitationId.toInt())))
        mockMvc.perform(get(incoming).header("Authorization", bearer(partnerMember))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data").isEmpty)
        val answer = "$invitePath/$invitationId/response"
        val accept = """{"accept":true}"""
        mockMvc.perform(post(answer).header("Authorization", bearer(partnerMember))
            .contentType(MediaType.APPLICATION_JSON).content(accept)).andExpect(status().isForbidden)
        mockMvc.perform(post(answer).header("Authorization", bearer(partnerManager))
            .contentType(MediaType.APPLICATION_JSON).content(accept)).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
        mockMvc.perform(post(answer).header("Authorization", bearer(partnerColleague))
            .contentType(MediaType.APPLICATION_JSON).content(accept)).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))

        mockMvc.perform(get("/api/dashboard/events/page").header("Authorization", bearer(partnerColleague)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.items[*].id", hasItem(eventId.toInt())))
        // Accepting the co-host invitation grants dashboard access, but does not publish either draft.
        mockMvc.perform(get("/api/events/page").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[*].id", not(hasItem(eventId.toInt()))))
            .andExpect(jsonPath("$.data.items[*].id", not(hasItem(childId.toInt()))))
        mockMvc.perform(get("/api/events/$childId").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isNotFound)
        mockMvc.perform(get("/api/dashboard/events/$childId").header("Authorization", bearer(partnerColleague)))
            .andExpect(status().isOk)
        transactionTemplate.executeWithoutResult {
            assertThat(allowedCrewRepository.findByEventId(eventId)).isEmpty()
            assertThat(allowedCrewRepository.findByEventId(childId)).isEmpty()
            assertThat(eventRepository.findById(childId).orElseThrow().hostCrew).isNull()
        }
        mockMvc.perform(get("$console/participants").header("Authorization", bearer(partnerColleague)))
            .andExpect(status().isOk)
        mockMvc.perform(get("$console/payment-policy").header("Authorization", bearer(partnerColleague)))
            .andExpect(status().isOk)
        mockMvc.perform(get("$console/consents").header("Authorization", bearer(partnerColleague)))
            .andExpect(status().isOk)
        mockMvc.perform(patch(console).header("Authorization", bearer(partnerColleague))
            .contentType(MediaType.APPLICATION_JSON).content("""{"status":"OPEN"}""")).andExpect(status().isOk)
        mockMvc.perform(patch("/api/dashboard/events/$childId").header("Authorization", bearer(partnerColleague))
            .contentType(MediaType.APPLICATION_JSON).content("""{"status":"OPEN"}""")).andExpect(status().isOk)
        mockMvc.perform(get("/api/events/page").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[*].id", hasItem(eventId.toInt())))
            .andExpect(jsonPath("$.data.items[*].id", hasItem(childId.toInt())))
        mockMvc.perform(get("/api/events/$childId").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.hostCrewId").value(host.id!!.toInt()))
        mockMvc.perform(get("/api/events/$eventId").header("Authorization", bearer(partnerMember)))
            .andExpect(status().isOk)
        mockMvc.perform(get(console).header("Authorization", bearer(partnerMember))).andExpect(status().isForbidden)

        transactionTemplate.executeWithoutResult {
            crewMembershipRepository.findByAccountAndStatus(partnerColleague, CrewMembershipStatus.ACTIVE)
                .orElseThrow().changeRole(CrewRole.CREW_MEMBER)
        }
        mockMvc.perform(get(console).header("Authorization", bearer(partnerColleague))).andExpect(status().isForbidden)
        mockMvc.perform(get("/api/dashboard/events/page").header("Authorization", bearer(partnerColleague)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.items").isEmpty)
        mockMvc.perform(get(console).header("Authorization", bearer(hostColleague))).andExpect(status().isOk)
    }

    @Test
    fun crewAdminCannotEditEventUnlessInOrganizerGroup() {
        val school = saveSchool()
        val crewAdmin = saveProfiledAccount(school)
        val crew = saveCrew(school)
        makeCrewAdmin(crewAdmin, crew)

        val group = saveOrganizerGroup()
        val creator = saveAccount()
        val event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN)

        val updatePayload = objectMapper.writeValueAsString(
            mapOf(
                "title" to "Updated Title",
                "startsAt" to nowKst().plusDays(2).withNano(0).toString(),
                "capacity" to 20,
                "visibilityType" to "PUBLIC",
                "joinPolicy" to "INSTANT"
            )
        )

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}", event.id)
                .header("Authorization", bearer(crewAdmin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatePayload)
        ).andExpect(status().isForbidden)
    }

    @Test
    fun organizerGroupEditorCanCreateAndEditEvent() {
        val editor = saveAccount()
        val editorCrew = saveCrew(saveSchool())
        makeCrewAdmin(editor, editorCrew)
        val group = saveOrganizerGroup()
        addGroupMembership(group, editor, EventOrganizerGroupRole.EVENT_GROUP_MANAGER)

        val applicationStartsAt = nowKst().plusHours(1)
        val createPayload = objectMapper.writeValueAsString(
            mapOf(
                "title" to "Editor Event",
                "applicationStartsAt" to applicationStartsAt.toString(),
                "startsAt" to nowKst().plusDays(1).toString(),
                "capacity" to 15,
                "visibilityType" to "PUBLIC",
                "joinPolicy" to "INSTANT",
                "organizerGroupId" to group.id
            )
        )

        val response = mockMvc.perform(
            post("/api/dashboard/events")
                .header("Authorization", bearer(editor))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createPayload)
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.title").value("Editor Event"))
            .andExpect(jsonPath("$.data.planningMode").value("MANAGER_PLANNED"))
            .andExpect(jsonPath("$.data.applicationStartsAt").value(org.hamcrest.Matchers.startsWith(applicationStartsAt.toString().substring(0, 16))))
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andReturn().response.contentAsString

        val eventId = objectMapper.readTree(response).path("data").path("id").asLong()

        val updatePayload = objectMapper.writeValueAsString(
            mapOf(
                "title" to "Editor Event Updated",
                "planningMode" to "MEMBER_PLANNED",
                "startsAt" to nowKst().plusDays(2).withNano(0).toString(),
                "capacity" to 25,
                "visibilityType" to "PUBLIC",
                "joinPolicy" to "INSTANT"
            )
        )

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}", eventId)
                .header("Authorization", bearer(editor))
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatePayload)
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.title").value("Editor Event Updated"))
            .andExpect(jsonPath("$.data.planningMode").value("MEMBER_PLANNED"))
            .andExpect(jsonPath("$.data.capacity").value(25))
    }

    @Test
    fun eventManagerCanOpenDraftWithStatusOnlyPatchWithoutErasingEventDetails() {
        val manager = saveAccount()
        val managerCrew = saveCrew(saveSchool())
        makeCrewAdmin(manager, managerCrew)
        val group = saveOrganizerGroup()
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER)
        val event = saveEvent(manager, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.DRAFT)
        val originalTitle = event.title
        val originalStartsAt = event.startsAt
        val originalCapacity = event.capacity

        fun invitePermission(expected: Boolean) {
            mockMvc.perform(get("/api/events/{eventId}", event.id).header("Authorization", bearer(manager)))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.canInviteGuests").value(expected))
        }
        invitePermission(false)
        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}", event.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("status" to "OPEN")))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("OPEN"))
            .andExpect(jsonPath("$.data.title").value(originalTitle))
            .andExpect(jsonPath("$.data.capacity").value(originalCapacity))

        invitePermission(true)
        val reloaded = eventRepository.findById(event.id!!).orElseThrow()
        assertThat(reloaded.title).isEqualTo(originalTitle)
        assertThat(reloaded.startsAt.withNano(0)).isEqualTo(originalStartsAt.withNano(0))
        assertThat(reloaded.capacity).isEqualTo(originalCapacity)
    }

    @Test
    fun crewMemberCanViewCrewLimitedEventOnlyIfCrewAllowed() {
        val school = saveSchool()
        val member = saveProfiledAccount(school)
        val crewA = saveCrew(school)
        val crewB = saveCrew(school)
        makeCrewMember(member, crewA)

        val group = saveOrganizerGroup()
        val creator = saveAccount()
        val eventLimitedToB = saveEvent(creator, group, VisibilityType.CREW_LIMITED, JoinPolicy.INSTANT, EventStatus.OPEN)
        allowCrewForEvent(eventLimitedToB, crewB)

        val eventLimitedToA = saveEvent(creator, group, VisibilityType.CREW_LIMITED, JoinPolicy.INSTANT, EventStatus.OPEN)
        allowCrewForEvent(eventLimitedToA, crewA)

        mockMvc.perform(
            get("/api/events/{eventId}", eventLimitedToB.id)
                .header("Authorization", bearer(member))
        ).andExpect(status().isNotFound)

        mockMvc.perform(
            get("/api/events/{eventId}", eventLimitedToA.id)
                .header("Authorization", bearer(member))
        ).andExpect(status().isOk)
    }

    @Test
    fun publicEventIsVisibleToNormalUsers() {
        val school = saveSchool()
        val user = saveProfiledAccount(school)

        val group = saveOrganizerGroup()
        val creator = saveAccount()
        val event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN)

        mockMvc.perform(
            get("/api/events/{eventId}", event.id)
                .header("Authorization", bearer(user))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.title").value(event.title))
            .andExpect(jsonPath("$.data.canInviteGuests").value(false))
    }

    @Test
    fun closedEventCannotBeJoined() {
        val school = saveSchool()
        val user = saveProfiledAccount(school)

        val group = saveOrganizerGroup()
        val creator = saveAccount()
        val event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.CLOSED)

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(user))
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Closed event cannot be joined"))
    }

    @Test
    fun eventCannotBeJoinedBeforeApplicationStartTime() {
        val school = saveSchool()
        val user = saveProfiledAccount(school)

        val group = saveOrganizerGroup()
        val event = saveEvent(
            saveAccount(),
            group,
            VisibilityType.PUBLIC,
            JoinPolicy.INSTANT,
            EventStatus.OPEN,
            false,
            null,
            nowKst().plusHours(1)
        )

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(user))
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Event applications have not opened yet"))
    }

    @Test
    fun approvalRequiredEventCreatesPendingParticipant() {
        val school = saveSchool()
        val user = saveProfiledAccount(school)

        val group = saveOrganizerGroup()
        val creator = saveAccount()
        val event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.APPROVAL_REQUIRED, EventStatus.OPEN)

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(user))
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("PENDING"))
    }

    @Test
    fun crewMemberLimitRejectsAnotherJoinedMemberFromSameCrew() {
        val school = saveSchool()
        val crew = saveCrew(school)
        val firstMember = saveProfiledAccount(school)
        val secondMember = saveProfiledAccount(school)
        makeCrewMember(firstMember, crew)
        makeCrewMember(secondMember, crew)

        val group = saveOrganizerGroup()
        val event = saveEvent(
            saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, false, 1
        )

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(firstMember))
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("JOINED"))

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(secondMember))
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Crew member limit exceeded"))

        mockMvc.perform(
            get("/api/events/{eventId}", event.id)
                .header("Authorization", bearer(secondMember))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.crewMemberLimit").value(1))
    }

    @Test
    fun crewMemberLimitIsEnforcedWhenManagerApprovesPendingMembers() {
        val school = saveSchool()
        val crew = saveCrew(school)
        val firstMember = saveProfiledAccount(school)
        val secondMember = saveProfiledAccount(school)
        makeCrewMember(firstMember, crew)
        makeCrewMember(secondMember, crew)

        val group = saveOrganizerGroup()
        val manager = saveAccount()
        makeCrewAdmin(manager, crew)
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER)
        val event = saveEvent(
            saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.APPROVAL_REQUIRED, EventStatus.OPEN, false, 1
        )

        for (member in listOf(firstMember, secondMember)) {
            mockMvc.perform(
                post("/api/events/{eventId}/join", event.id)
                    .header("Authorization", bearer(member))
            ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.data.status").value("PENDING"))
        }

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/participants/{userId}", event.id, firstMember.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("status" to "JOINED")))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("JOINED"))

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/participants/{userId}", event.id, secondMember.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("status" to "JOINED")))
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Crew member limit exceeded"))
    }

    @Test
    fun participantNamesIncludeCancelledHistoryAndRemainRestrictedToManagers() {
        val school = saveSchool()
        val joined = saveProfiledAccount(school)
        val cancelled = saveProfiledAccount(school)
        val unprofiled = saveAccount()
        val manager = saveAccount()
        val group = saveOrganizerGroup()
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_OWNER)
        val event = saveEvent(manager, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN)
        transactionTemplate.executeWithoutResult {
            listOf(joined to ParticipantStatus.JOINED, cancelled to ParticipantStatus.CANCELLED,
                unprofiled to ParticipantStatus.PENDING).forEach { (account, participantStatus) ->
                participantRepository.saveAndFlush(EventParticipant(
                    event = event, account = account, status = participantStatus, joinedAt = nowKst()
                ))
            }
        }
        val result = mockMvc.perform(get("/api/dashboard/events/{eventId}/participants", event.id)
            .header("Authorization", bearer(manager)))
            .andExpect(status().isOk).andReturn()
        val participants = objectMapper.readTree(result.response.contentAsString)["data"]
            .associateBy { it["userId"].asLong() }
        assertThat(participants).hasSize(3)
        for (account in listOf(joined, cancelled)) {
            assertThat(participants[account.id]!!["userName"].asText()).isEqualTo(
                accountProfileRepository.findById(account.id!!).orElseThrow().displayName
            )
        }
        assertThat(participants[cancelled.id]!!["status"].asText()).isEqualTo("CANCELLED")
        assertThat(participants[unprofiled.id]!!["userName"].isNull).isTrue()
        mockMvc.perform(get("/api/dashboard/events/{eventId}/participants", event.id)
            .header("Authorization", bearer(joined))).andExpect(status().isForbidden)
        mockMvc.perform(get("/api/dashboard/events/{eventId}/participants", event.id))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun managerCanSetAndClearParticipantPaymentStatusAndMemo() {
        val school = saveSchool()
        val member = saveProfiledAccount(school)
        val group = saveOrganizerGroup()
        val manager = saveAccount()
        val managerCrew = saveCrew(school)
        makeCrewAdmin(manager, managerCrew)
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER)
        val event = saveEvent(
            saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, false
        )

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(member))
        ).andExpect(status().isCreated)

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/participants/{userId}/management", event.id, member.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "paymentStatus" to "PAID",
                            "managerMemo" to "입금자명 확인 완료"
                        )
                    )
                )
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))
            .andExpect(jsonPath("$.data.managerMemo").value("입금자명 확인 완료"))
            .andExpect(jsonPath("$.data.userName").value(accountProfileRepository.findById(member.id!!).orElseThrow().displayName))

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/participants/{userId}/management", event.id, member.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentStatus\":null,\"managerMemo\":null}")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.paymentStatus").doesNotExist())
            .andExpect(jsonPath("$.data.managerMemo").doesNotExist())
            .andExpect(jsonPath("$.data.userName").value(accountProfileRepository.findById(member.id!!).orElseThrow().displayName))
    }

    @Test
    fun chatAccessIsManagedSeparatelyAndVisibleOnlyToJoinedParticipants() {
        val school = saveSchool()
        val manager = saveAccount()
        val managerCrew = saveCrew(school)
        makeCrewAdmin(manager, managerCrew)
        val group = saveOrganizerGroup()
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER)

        val joinedMember = saveProfiledAccount(school)
        val outsider = saveProfiledAccount(school)
        val event = saveEvent(
            saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, false
        )

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "chatUrl" to "https://open.kakao.com/o/example",
                            "chatPasscode" to " 2468 ",
                            "chatInstructions" to " 닉네임을 이름으로 설정해 주세요. "
                        )
                    )
                )
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chatUrl").value("https://open.kakao.com/o/example"))
            .andExpect(jsonPath("$.data.chatPasscode").value("2468"))
            .andExpect(jsonPath("$.data.chatInstructions").value("닉네임을 이름으로 설정해 주세요."))

        mockMvc.perform(
            get("/api/events/{eventId}", event.id)
                .header("Authorization", bearer(outsider))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
            .andExpect(jsonPath("$.data.chatPasscode").doesNotExist())
            .andExpect(jsonPath("$.data.chatInstructions").doesNotExist())

        mockMvc.perform(
            get("/api/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(outsider))
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(outsider))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"chatUrl\":\"https://example.com/unauthorized\"}")
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(joinedMember))
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("JOINED"))

        mockMvc.perform(
            get("/api/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(joinedMember))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chatUrl").value("https://open.kakao.com/o/example"))
            .andExpect(jsonPath("$.data.chatPasscode").value("2468"))

        mockMvc.perform(
            post("/api/events/{eventId}/cancel", event.id)
                .header("Authorization", bearer(joinedMember))
        ).andExpect(status().isOk)

        mockMvc.perform(
            get("/api/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(joinedMember))
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"chatUrl\":\"http://insecure.example.com\"}")
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Chat URL must be a valid HTTPS URL"))

        mockMvc.perform(
            patch("/api/dashboard/events/{eventId}/chat-access", event.id)
                .header("Authorization", bearer(manager))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"chatUrl\":\"\",\"chatPasscode\":\"ignored\"}")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
            .andExpect(jsonPath("$.data.chatPasscode").doesNotExist())
            .andExpect(jsonPath("$.data.chatInstructions").doesNotExist())
    }

    @Test
    fun certifiedManagersCanFormGroupAndSnapshotCrewsIntoLimitedEvent() {
        val firstSchool = saveSchool()
        val secondSchool = saveSchool()
        val firstCrew = saveCrew(firstSchool)
        val secondCrew = saveCrew(secondSchool)
        val owner = saveAccount()
        val invitedManager = saveAccount()
        val ordinaryMember = saveAccount()
        makeCrewAdmin(owner, firstCrew)
        makeCrewAdmin(invitedManager, secondCrew)
        makeCrewMember(ordinaryMember, firstCrew)

        val groupResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Joint Winter Managers")))
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.name").value("Joint Winter Managers"))
            .andReturn().response.contentAsString
        val groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong()

        mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "userCode" to ordinaryMember.publicCode,
                            "role" to "EVENT_GROUP_MANAGER"
                        )
                    )
                )
        ).andExpect(status().isForbidden)

        val invitationResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "userCode" to invitedManager.publicCode,
                            "role" to "EVENT_GROUP_MANAGER"
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.invitedCrewId").value(secondCrew.id))
            .andReturn().response.contentAsString
        val invitationId = objectMapper.readTree(invitationResponse).path("data").path("id").asLong()

        mockMvc.perform(
            post("/api/dashboard/organizer-group-invitations/{invitationId}/accept", invitationId)
                .header("Authorization", bearer(invitedManager))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.crewId").value(secondCrew.id))
            .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_MANAGER"))

        mockMvc.perform(
            get("/api/dashboard/organizer-groups/{groupId}/crews", groupId)
                .header("Authorization", bearer(owner))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(2))

        val eventResponse = mockMvc.perform(
            post("/api/dashboard/events")
                .header("Authorization", bearer(invitedManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "title" to "Joint Crew Event",
                            "startsAt" to nowKst().plusDays(3).withNano(0).toString(),
                            "capacity" to 20,
                            "kusbfAssociated" to false,
                            "visibilityType" to "CREW_LIMITED",
                            "joinPolicy" to "INSTANT",
                            "organizerGroupId" to groupId
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val eventId = objectMapper.readTree(eventResponse).path("data").path("id").asLong()

        assertThat(allowedCrewRepository.findByEventId(eventId))
            .extracting<Long> { it.crew.id }
            .containsExactlyInAnyOrder(firstCrew.id, secondCrew.id)
    }

    @Test
    fun captainInheritsManagerAccessFromRole() {
        val crew = saveCrew(saveSchool())
        val captain = saveAccount()
        makeCrewRole(captain, crew, CrewRole.CREW_CAPTAIN)

        mockMvc.perform(
            get("/api/operations/context")
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.permissions[?(@ == 'RESERVATIONS_MANAGE')]").exists())
            .andExpect(jsonPath("$.data.permissions[?(@ == 'EVENT_GROUPS_CREATE')]").exists())
            .andExpect(jsonPath("$.data.permissions[?(@ == 'PARTIES_CREATE')]").exists())

        mockMvc.perform(
            get("/api/operations/crews/{crewId}/members", crew.id)
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].crewRole").value("CREW_CAPTAIN"))

        val groupResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Captain Group")))
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong()

        mockMvc.perform(
            post("/api/dashboard/events")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "title" to "Captain Event",
                            "startsAt" to nowKst().plusDays(3).withNano(0).toString(),
                            "capacity" to 20,
                            "kusbfAssociated" to false,
                            "visibilityType" to "PUBLIC",
                            "joinPolicy" to "INSTANT",
                            "organizerGroupId" to groupId
                        )
                    )
                )
        ).andExpect(status().isCreated)
    }

    @Test
    fun ownerCanTransferGroupOwnershipToAnotherManagerAndMemberListShowsNames() {
        val ownerSchool = saveSchool()
        val targetSchool = saveSchool()
        val ownerCrew = saveCrew(ownerSchool)
        val targetCrew = saveCrew(targetSchool)
        val owner = saveProfiledAccount(ownerSchool)
        val targetManager = saveProfiledAccount(targetSchool)
        makeCrewAdmin(owner, ownerCrew)
        makeCrewAdmin(targetManager, targetCrew)
        val ownerName = accountProfileRepository.findByAccount(owner).orElseThrow().displayName
        val targetName = accountProfileRepository.findByAccount(targetManager).orElseThrow().displayName

        val groupResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Transferable Group")))
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong()

        val invitationResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "userCode" to targetManager.publicCode,
                            "role" to "EVENT_GROUP_MANAGER"
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val invitationId = objectMapper.readTree(invitationResponse).path("data").path("id").asLong()

        mockMvc.perform(
            post("/api/dashboard/organizer-group-invitations/{invitationId}/accept", invitationId)
                .header("Authorization", bearer(targetManager))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.userName").value(targetName))

        mockMvc.perform(
            get("/api/dashboard/organizer-groups/{groupId}/members", groupId)
                .header("Authorization", bearer(owner))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[?(@.userId == ${owner.id})].userName").value(hasItem(ownerName)))
            .andExpect(jsonPath("$.data[?(@.userId == ${targetManager.id})].userName").value(hasItem(targetName)))

        mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/ownership/transfer", groupId)
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("targetAccountId" to targetManager.id)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.userId").value(targetManager.id))
            .andExpect(jsonPath("$.data.userName").value(targetName))
            .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_OWNER"))

        mockMvc.perform(
            get("/api/dashboard/organizer-groups/{groupId}/members", groupId)
                .header("Authorization", bearer(targetManager))
        ).andExpect(status().isOk)
            .andExpect(
                jsonPath("$.data[?(@.userId == ${owner.id})].role")
                    .value(hasItem("EVENT_GROUP_MANAGER"))
            )
            .andExpect(
                jsonPath("$.data[?(@.userId == ${targetManager.id})].role")
                    .value(hasItem("EVENT_GROUP_OWNER"))
            )

        mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/ownership/transfer", groupId)
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("targetAccountId" to targetManager.id)))
        ).andExpect(status().isForbidden)
    }

    @Test
    fun ownerCanSearchAndAddEligibleManagerDirectly() {
        val ownerSchool = saveSchool()
        val targetSchool = saveSchool()
        val ownerCrew = saveCrew(ownerSchool)
        val targetCrew = saveCrew(targetSchool)
        val owner = saveProfiledAccount(ownerSchool)
        val target = saveProfiledAccount(targetSchool)
        makeCrewAdmin(owner, ownerCrew)
        makeCrewAdmin(target, targetCrew)
        `when`(developerAccess.isDeveloper(owner.id!!)).thenReturn(true)
        val targetName = accountProfileRepository.findByAccount(target).orElseThrow().displayName

        val groupResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Direct Add Group")))
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong()

        mockMvc.perform(
            get("/api/dashboard/organizer-groups/{groupId}/direct-add-candidates", groupId)
                .header("Authorization", bearer(owner))
                .param("query", targetName)
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].accountId").value(target.id))
            .andExpect(jsonPath("$.data[0].displayName").value(targetName))
            .andExpect(jsonPath("$.data[0].crewId").value(targetCrew.id))

        mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/members", groupId)
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "accountId" to target.id,
                            "role" to "EVENT_GROUP_VIEWER"
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.userId").value(target.id))
            .andExpect(jsonPath("$.data.crewId").value(targetCrew.id))
            .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_VIEWER"))

        mockMvc.perform(
            get("/api/dashboard/organizer-groups/{groupId}/direct-add-candidates", groupId)
                .header("Authorization", bearer(owner))
                .param("query", targetName)
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data").isEmpty)

        val ordinaryOwner = saveProfiledAccount(ownerSchool)
        makeCrewAdmin(ordinaryOwner, ownerCrew)
        mockMvc.perform(
            get("/api/dashboard/organizer-groups/{groupId}/direct-add-candidates", groupId)
                .header("Authorization", bearer(ordinaryOwner))
                .param("query", targetName)
        ).andExpect(status().isForbidden)
    }

    @Test
    fun captainGrantsAndRevokesCrewAndEventAccessWithOneRole() {
        val crew = saveCrew(saveSchool())
        val captain = saveAccount()
        val member = saveAccount()
        val outsider = saveAccount()
        makeCrewRole(captain, crew, CrewRole.CREW_CAPTAIN)
        makeCrewMember(member, crew)

        mockMvc.perform(
            post("/api/crews/{crewId}/managers/{accountId}", crew.id, outsider.id)
                .header("Authorization", bearer(captain))
        ).andExpect(status().isNotFound)
        mockMvc.perform(
            post("/api/crews/{crewId}/managers/{accountId}", crew.id, member.id)
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/api/crews/{crewId}/managers/{accountId}", crew.id, member.id)
                .header("Authorization", bearer(member))
        ).andExpect(status().isForbidden)
        mockMvc.perform(
            get("/api/operations/context").header("Authorization", bearer(member))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.permissions").value(hasItem("RESERVATIONS_MANAGE")))
            .andExpect(jsonPath("$.data.permissions").value(hasItem("CREW_MEMBERS_MANAGE")))
            .andExpect(jsonPath("$.data.permissions").value(hasItem("EVENT_GROUPS_CREATE")))
            .andExpect(jsonPath("$.data.permissions[?(@ == 'CREW_MANAGERS_ASSIGN')]").isEmpty)

        val groupResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Unified Manager Group")))
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong()
        assertThat(organizerGroupService.canManageParties(member, groupId)).isTrue()

        mockMvc.perform(
            delete("/api/crews/{crewId}/managers/{accountId}", crew.id, member.id)
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
        mockMvc.perform(
            get("/api/operations/crews/{crewId}/members", crew.id)
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[?(@.accountId == ${member.id})].crewRole").value(hasItem("CREW_MEMBER")))
        mockMvc.perform(
            get("/api/operations/context").header("Authorization", bearer(member))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.permissions[0]").value("EVENT_GROUPS_VIEW"))
            .andExpect(jsonPath("$.data.permissions[1]").doesNotExist())
        assertThat(organizerGroupService.canManageParties(member, groupId)).isFalse()
    }

    @Test
    fun bothStoredInvitePoliciesAcceptCrewManagersAndCaptains() {
        val ownerCrew = saveCrew(saveSchool())
        val invitedCrew = saveCrew(saveSchool())
        val captainCrew = saveCrew(saveSchool())
        val owner = saveAccount()
        val invitedManager = saveAccount()
        val captain = saveAccount()
        makeCrewAdmin(owner, ownerCrew)
        makeCrewRole(
            invitedManager,
            invitedCrew,
            CrewRole.CREW_MANAGER
        )
        makeCrewRole(captain, captainCrew, CrewRole.CREW_CAPTAIN)

        val groupResponse = mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Policy Based Group")))
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong()

        val strictResponse = mockMvc.perform(
            post(
                "/api/dashboard/organizer-groups/{groupId}/invite-links", groupId
            ).header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "role" to "EVENT_GROUP_VIEWER",
                            "expiresInHours" to 24,
                            "maxUses" to 1
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.inviteLink.status").value("ACTIVE"))
            .andReturn().response.contentAsString
        val strictToken = objectMapper.readTree(strictResponse).path("data").path("token").asText()

        mockMvc.perform(
            post("/api/organizer-group-invite-links/preview")
                .header("Authorization", bearer(invitedManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("token" to strictToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.eligible").value(true))

        mockMvc.perform(
            get("/api/operations/context")
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.permissions[?(@ == 'EVENT_GROUPS_CREATE')]").exists())
            .andExpect(jsonPath("$.data.permissions[?(@ == 'PARTIES_CREATE')]").exists())

        mockMvc.perform(
            get("/api/operations/crews/{crewId}/members", captainCrew.id)
                .header("Authorization", bearer(captain))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].crewRole").value("CREW_CAPTAIN"))

        mockMvc.perform(
            post("/api/dashboard/organizer-groups")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("name" to "Captain Group")))
        ).andExpect(status().isCreated)

        mockMvc.perform(
            post("/api/organizer-group-invite-links/preview")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("token" to strictToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.eligible").value(true))
            .andExpect(jsonPath("$.data.eligibilityReason").value("Eligible as a crew manager"))

        mockMvc.perform(
            post("/api/organizer-group-invite-links/accept")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("token" to strictToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.groupId").value(groupId))
            .andExpect(jsonPath("$.data.crewId").value(captainCrew.id))
            .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_VIEWER"))

        assertThat(organizerGroupService.canManageParties(captain, groupId)).isFalse()
        mockMvc.perform(
            post("/api/dashboard/organizer-groups/{groupId}/invite-links", groupId)
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "role" to "EVENT_GROUP_MANAGER",
                            "eligibilityPolicy" to "ASSIGNED_EVENT_MANAGER_ONLY",
                            "expiresInHours" to 24,
                            "maxUses" to 1
                        )
                    )
                )
        ).andExpect(status().isForbidden)

        val leaderResponse = mockMvc.perform(
            post(
                "/api/dashboard/organizer-groups/{groupId}/invite-links", groupId
            ).header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "role" to "EVENT_GROUP_MANAGER",
                            "eligibilityPolicy" to "CREW_LEADERS_OR_EVENT_MANAGERS",
                            "expiresInHours" to 168,
                            "maxUses" to 1
                        )
                    )
                )
        ).andExpect(status().isCreated)
            .andReturn().response.contentAsString
        val leaderToken = objectMapper.readTree(leaderResponse).path("data").path("token").asText()

        mockMvc.perform(
            post("/api/organizer-group-invite-links/preview")
                .header("Authorization", bearer(invitedManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("token" to leaderToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.eligible").value(true))

        mockMvc.perform(
            post("/api/organizer-group-invite-links/accept")
                .header("Authorization", bearer(invitedManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("token" to leaderToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.groupId").value(groupId))
            .andExpect(jsonPath("$.data.crewId").value(invitedCrew.id))
            .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_MANAGER"))

        mockMvc.perform(
            post("/api/organizer-group-invite-links/preview")
                .header("Authorization", bearer(invitedManager))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("token" to leaderToken)))
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("EXHAUSTED"))
            .andExpect(jsonPath("$.data.eligible").value(false))
    }

    @Test
    fun kusbfEventRequiresActiveKusbfCrewMembershipRegardlessOfLegacyUserType() {
        val school = saveSchool()
        val unassociatedUser = saveProfiledAccount(school)
        val crewMember = saveProfiledAccount(school)

        val kusbfCrew = saveCrew(school)
        makeCrewMember(crewMember, kusbfCrew)

        val group = saveOrganizerGroup()
        val creator = saveAccount()
        val event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, true)

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(unassociatedUser))
        ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.message").value("KUSBF event requires membership in an active KUSBF-associated crew"))

        mockMvc.perform(
            post("/api/events/{eventId}/join", event.id)
                .header("Authorization", bearer(crewMember))
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("JOINED"))
    }

    @Test
    fun eventCreatorHasNoSpecialEditDeletePermissionUnlessInOrganizerGroupOrPlatformAdmin() {
        val creator = saveAccount()
        val group = saveOrganizerGroup()
        val event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN)

        mockMvc.perform(
            delete("/api/dashboard/events/{eventId}", event.id)
                .header("Authorization", bearer(creator))
        ).andExpect(status().isForbidden)

        val admin = savePlatformAdmin()
        mockMvc.perform(
            delete("/api/dashboard/events/{eventId}", event.id)
                .header("Authorization", bearer(admin))
        ).andExpect(status().isOk)
    }
}
