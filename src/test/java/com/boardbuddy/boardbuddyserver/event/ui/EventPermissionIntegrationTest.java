package com.boardbuddy.boardbuddyserver.event.ui;

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus;
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType;
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupService;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class EventPermissionIntegrationTest {

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4")
            .withInitScripts(
                    "db/schema/10_identity.sql",
                    "db/schema/20_organization.sql",
                    "db/schema/30_events.sql",
                    "db/schema/40_reservations.sql",
                    "db/schema/50_notifications.sql",
                    "db/schema/90_views.sql"
            );

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.MySQLDialect");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountProfileRepository accountProfileRepository;

    @Autowired
    private SchoolRepository schoolRepository;

    @Autowired
    private CoreCrewRepository crewRepository;

    @Autowired
    private CrewMembershipRepository crewMembershipRepository;

    @Autowired
    private CrewEventManagerAssignmentRepository eventManagerAssignmentRepository;

    @Autowired
    private OrganizerGroupService organizerGroupService;

    @MockitoBean
    private SchoolManagementDeveloperAccess developerAccess;

    @Autowired
    private EventOrganizerGroupRepository organizerGroupRepository;

    @Autowired
    private EventOrganizerGroupMembershipRepository groupMembershipRepository;

    @Autowired
    private EventOrganizerGroupCrewRepository groupCrewRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EventParticipantRepository participantRepository;

    @Autowired
    private EventAllowedCrewRepository allowedCrewRepository;

    @Autowired
    private FoundationJwtService jwtService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    // --- Helpers to Setup Test Data ---

    private Account saveAccount() {
        return transactionTemplate.execute(status -> accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build()));
    }

    private Account savePlatformAdmin() {
        return transactionTemplate.execute(status -> accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .isPlatformAdmin(true)
                .build()));
    }

    private School saveSchool() {
        return transactionTemplate.execute(status -> schoolRepository.saveAndFlush(School.builder()
                .name("School " + nextValue())
                .build()));
    }

    private Account saveProfiledAccount(School school) {
        return transactionTemplate.execute(status -> {
            Account account = accountRepository.saveAndFlush(Account.builder()
                    .status(AccountStatus.ACTIVE)
                    .build());
            int value = nextValue();
            accountProfileRepository.saveAndFlush(AccountProfile.builder()
                    .account(account)
                    .displayName("Member " + value)
                    .gender(ProfileGender.FEMALE)
                    .school(schoolRepository.getReferenceById(school.getId()))
                    .studentNumber("ST-" + value)
                    .build());
            return account;
        });
    }

    private CoreCrew saveCrew(School school) {
        return transactionTemplate.execute(status -> crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Crew " + nextValue())
                .affiliatedSchool(school)
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(10)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPin("1234")
                .crewPinHash("hash")
                .build()));
    }

    private void makeCrewAdmin(Account account, CoreCrew crew) {
        transactionTemplate.executeWithoutResult(status -> {
            crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                    .account(account)
                    .crew(crew)
                    .role(CrewRole.CREW_MANAGER)
                    .status(CrewMembershipStatus.ACTIVE)
                    .joinedAt(LocalDateTime.now())
                    .build());
            eventManagerAssignmentRepository.saveAndFlush(CrewEventManagerAssignment.builder()
                    .crew(crew)
                    .account(account)
                    .grantedByAccount(account)
                    .build());
        });
    }

    private void makeCrewMember(Account account, CoreCrew crew) {
        transactionTemplate.executeWithoutResult(status -> {
            crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                    .account(account)
                    .crew(crew)
                    .role(CrewRole.CREW_MEMBER)
                    .status(CrewMembershipStatus.ACTIVE)
                    .joinedAt(LocalDateTime.now())
                    .build());
        });
    }

    private void makeCrewRoleWithoutEventManagerAssignment(Account account, CoreCrew crew, CrewRole role) {
        transactionTemplate.executeWithoutResult(status -> crewMembershipRepository.saveAndFlush(
                CrewMembership.builder()
                        .account(account)
                        .crew(crew)
                        .role(role)
                        .status(CrewMembershipStatus.ACTIVE)
                        .joinedAt(LocalDateTime.now())
                        .build()
        ));
    }

    private EventOrganizerGroup saveOrganizerGroup() {
        return transactionTemplate.execute(status -> organizerGroupRepository.saveAndFlush(
                EventOrganizerGroup.builder().name("Group " + nextValue()).build()
        ));
    }

    private void addGroupMembership(EventOrganizerGroup group, Account account, EventOrganizerGroupRole role) {
        transactionTemplate.executeWithoutResult(status -> {
            CrewMembership crewMembership = crewMembershipRepository
                    .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                    .orElse(null);
            groupMembershipRepository.saveAndFlush(EventOrganizerGroupMembership.builder()
                    .eventOrganizerGroup(group)
                    .account(account)
                    .crew(crewMembership == null ? null : crewMembership.getCrew())
                    .role(role)
                    .build());
            if (crewMembership != null && !groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(
                    group.getId(), crewMembership.getCrew().getId()
            )) {
                groupCrewRepository.saveAndFlush(EventOrganizerGroupCrew.builder()
                        .eventOrganizerGroup(group)
                        .crew(crewMembership.getCrew())
                        .build());
            }
        });
    }

    private Event saveEvent(Account creator, EventOrganizerGroup group, VisibilityType visibility, JoinPolicy joinPolicy, EventStatus status) {
        return saveEvent(creator, group, visibility, joinPolicy, status, false);
    }

    private Event saveEvent(Account creator, EventOrganizerGroup group, VisibilityType visibility, JoinPolicy joinPolicy, EventStatus status, boolean kusbfAssociated) {
        return saveEvent(creator, group, visibility, joinPolicy, status, kusbfAssociated, null);
    }

    private Event saveEvent(
            Account creator,
            EventOrganizerGroup group,
            VisibilityType visibility,
            JoinPolicy joinPolicy,
            EventStatus status,
            boolean kusbfAssociated,
            Integer crewMemberLimit
    ) {
        return saveEvent(creator, group, visibility, joinPolicy, status, kusbfAssociated, crewMemberLimit, null);
    }

    private Event saveEvent(
            Account creator,
            EventOrganizerGroup group,
            VisibilityType visibility,
            JoinPolicy joinPolicy,
            EventStatus status,
            boolean kusbfAssociated,
            Integer crewMemberLimit,
            LocalDateTime applicationStartsAt
    ) {
        return transactionTemplate.execute(txStatus -> eventRepository.saveAndFlush(Event.builder()
                .title("Event " + nextValue())
                .applicationStartsAt(applicationStartsAt)
                .startsAt(LocalDateTime.now().plusDays(1))
                .capacity(10)
                .crewMemberLimit(crewMemberLimit)
                .kusbfAssociated(kusbfAssociated)
                .status(status)
                .visibilityType(visibility)
                .joinPolicy(joinPolicy)
                .createdByUserId(creator.getId())
                .organizerGroup(group)
                .build()));
    }

    private void allowCrewForEvent(Event event, CoreCrew crew) {
        transactionTemplate.executeWithoutResult(txStatus -> {
            allowedCrewRepository.saveAndFlush(EventAllowedCrew.builder()
                    .event(event)
                    .crew(crew)
                    .build());
        });
    }

    private String bearer(Account account) {
        return "Bearer " + jwtService.generateAccessToken(account.getId());
    }

    private static int nextValue() {
        return SEQUENCE.incrementAndGet();
    }

    // --- Test Cases for the 7 boundary conditions ---

    /**
     * 1. Crew admin cannot edit a event unless they are also in the event's OrganizerGroup.
     */
    @Test
    void crewAdminCannotEditEventUnlessInOrganizerGroup() throws Exception {
        School school = saveSchool();
        Account crewAdmin = saveProfiledAccount(school);
        CoreCrew crew = saveCrew(school);
        makeCrewAdmin(crewAdmin, crew);

        EventOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        Event event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN);

        // Try to edit event
        String updatePayload = objectMapper.writeValueAsString(Map.of(
                "title", "Updated Title",
                "startsAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                "capacity", 20,
                "visibilityType", "PUBLIC",
                "joinPolicy", "INSTANT"
        ));

        mockMvc.perform(patch("/api/dashboard/events/{eventId}", event.getId())
                        .header("Authorization", bearer(crewAdmin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isForbidden());
    }

    /**
     * 2. OrganizerGroup editor can create/edit event events for that group.
     */
    @Test
    void organizerGroupEditorCanCreateAndEditEvent() throws Exception {
        Account editor = saveAccount();
        CoreCrew editorCrew = saveCrew(saveSchool());
        makeCrewAdmin(editor, editorCrew);
        EventOrganizerGroup group = saveOrganizerGroup();
        addGroupMembership(group, editor, EventOrganizerGroupRole.EVENT_GROUP_MANAGER);

        // 2a. Create event
        LocalDateTime applicationStartsAt = LocalDateTime.now().plusHours(1).withNano(0);
        String createPayload = objectMapper.writeValueAsString(Map.of(
                "title", "Editor Event",
                "applicationStartsAt", applicationStartsAt.toString(),
                "startsAt", LocalDateTime.now().plusDays(1).withNano(0).toString(),
                "capacity", 15,
                "visibilityType", "PUBLIC",
                "joinPolicy", "INSTANT",
                "organizerGroupId", group.getId()
        ));

        String response = mockMvc.perform(post("/api/dashboard/events")
                        .header("Authorization", bearer(editor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.title").value("Editor Event"))
                .andExpect(jsonPath("$.data.planningMode").value("MANAGER_PLANNED"))
                .andExpect(jsonPath("$.data.applicationStartsAt").value(applicationStartsAt.toString()))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();

        long eventId = objectMapper.readTree(response).path("data").path("id").asLong();

        // 2b. Edit event
        String updatePayload = objectMapper.writeValueAsString(Map.of(
                "title", "Editor Event Updated",
                "planningMode", "MEMBER_PLANNED",
                "startsAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                "capacity", 25,
                "visibilityType", "PUBLIC",
                "joinPolicy", "INSTANT"
        ));

        mockMvc.perform(patch("/api/dashboard/events/{eventId}", eventId)
                        .header("Authorization", bearer(editor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Editor Event Updated"))
                .andExpect(jsonPath("$.data.planningMode").value("MEMBER_PLANNED"))
                .andExpect(jsonPath("$.data.capacity").value(25));
    }

    @Test
    void eventManagerCanOpenDraftWithStatusOnlyPatchWithoutErasingEventDetails() throws Exception {
        Account manager = saveAccount();
        CoreCrew managerCrew = saveCrew(saveSchool());
        makeCrewAdmin(manager, managerCrew);
        EventOrganizerGroup group = saveOrganizerGroup();
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER);
        Event event = saveEvent(manager, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.DRAFT);
        String originalTitle = event.getTitle();
        LocalDateTime originalStartsAt = event.getStartsAt();
        Integer originalCapacity = event.getCapacity();

        mockMvc.perform(patch("/api/dashboard/events/{eventId}", event.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "OPEN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.title").value(originalTitle))
                .andExpect(jsonPath("$.data.capacity").value(originalCapacity));

        Event reloaded = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(reloaded.getTitle()).isEqualTo(originalTitle);
        assertThat(reloaded.getStartsAt()).isEqualTo(originalStartsAt);
        assertThat(reloaded.getCapacity()).isEqualTo(originalCapacity);
    }

    /**
     * 3. Normal crew member can view crew-limited event only if their crew is allowed.
     */
    @Test
    void crewMemberCanViewCrewLimitedEventOnlyIfCrewAllowed() throws Exception {
        School school = saveSchool();
        Account member = saveProfiledAccount(school);
        CoreCrew crewA = saveCrew(school);
        CoreCrew crewB = saveCrew(school);
        makeCrewMember(member, crewA); // member of Crew A, not Crew B

        EventOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        Event eventLimitedToB = saveEvent(creator, group, VisibilityType.CREW_LIMITED, JoinPolicy.INSTANT, EventStatus.OPEN);
        allowCrewForEvent(eventLimitedToB, crewB);

        Event eventLimitedToA = saveEvent(creator, group, VisibilityType.CREW_LIMITED, JoinPolicy.INSTANT, EventStatus.OPEN);
        allowCrewForEvent(eventLimitedToA, crewA);

        // Member attempts to view B-limited event -> Should return 404 (visibility safe response)
        mockMvc.perform(get("/api/events/{eventId}", eventLimitedToB.getId())
                        .header("Authorization", bearer(member)))
                .andExpect(status().isNotFound());

        // Member attempts to view A-limited event -> Should succeed
        mockMvc.perform(get("/api/events/{eventId}", eventLimitedToA.getId())
                        .header("Authorization", bearer(member)))
                .andExpect(status().isOk());
    }

    /**
     * 4. Public event is visible to normal users.
     */
    @Test
    void publicEventIsVisibleToNormalUsers() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        EventOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        Event event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN);

        mockMvc.perform(get("/api/events/{eventId}", event.getId())
                        .header("Authorization", bearer(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value(event.getTitle()));
    }

    /**
     * 5. Closed event cannot be joined.
     */
    @Test
    void closedEventCannotBeJoined() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        EventOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        Event event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.CLOSED);

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(user)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Closed event cannot be joined"));
    }

    @Test
    void eventCannotBeJoinedBeforeApplicationStartTime() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        EventOrganizerGroup group = saveOrganizerGroup();
        Event event = saveEvent(
                saveAccount(),
                group,
                VisibilityType.PUBLIC,
                JoinPolicy.INSTANT,
                EventStatus.OPEN,
                false,
                null,
                LocalDateTime.now().plusHours(1)
        );

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(user)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Event applications have not opened yet"));
    }

    /**
     * 6. Approval-required event creates PENDING participant instead of JOINED.
     */
    @Test
    void approvalRequiredEventCreatesPendingParticipant() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        EventOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        Event event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.APPROVAL_REQUIRED, EventStatus.OPEN);

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(user)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void crewMemberLimitRejectsAnotherJoinedMemberFromSameCrew() throws Exception {
        School school = saveSchool();
        CoreCrew crew = saveCrew(school);
        Account firstMember = saveProfiledAccount(school);
        Account secondMember = saveProfiledAccount(school);
        makeCrewMember(firstMember, crew);
        makeCrewMember(secondMember, crew);

        EventOrganizerGroup group = saveOrganizerGroup();
        Event event = saveEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, false, 1
        );

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(firstMember)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(secondMember)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Crew member limit exceeded"));

        mockMvc.perform(get("/api/events/{eventId}", event.getId())
                        .header("Authorization", bearer(secondMember)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.crewMemberLimit").value(1));
    }

    @Test
    void crewMemberLimitIsEnforcedWhenManagerApprovesPendingMembers() throws Exception {
        School school = saveSchool();
        CoreCrew crew = saveCrew(school);
        Account firstMember = saveProfiledAccount(school);
        Account secondMember = saveProfiledAccount(school);
        makeCrewMember(firstMember, crew);
        makeCrewMember(secondMember, crew);

        EventOrganizerGroup group = saveOrganizerGroup();
        Account manager = saveAccount();
        makeCrewAdmin(manager, crew);
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER);
        Event event = saveEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.APPROVAL_REQUIRED, EventStatus.OPEN, false, 1
        );

        for (Account member : List.of(firstMember, secondMember)) {
            mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                            .header("Authorization", bearer(member)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.status").value("PENDING"));
        }

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/participants/{userId}", event.getId(), firstMember.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "JOINED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/participants/{userId}", event.getId(), secondMember.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "JOINED"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Crew member limit exceeded"));
    }

    @Test
    void managerCanSetAndClearParticipantPaymentStatusAndMemo() throws Exception {
        School school = saveSchool();
        Account member = saveProfiledAccount(school);
        EventOrganizerGroup group = saveOrganizerGroup();
        Account manager = saveAccount();
        CoreCrew managerCrew = saveCrew(school);
        makeCrewAdmin(manager, managerCrew);
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER);
        Event event = saveEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, false
        );

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(member)))
                .andExpect(status().isCreated());

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/participants/{userId}/management", event.getId(), member.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "paymentStatus", "PAID",
                                "managerMemo", "입금자명 확인 완료"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.data.managerMemo").value("입금자명 확인 완료"));

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/participants/{userId}/management", event.getId(), member.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentStatus\":null,\"managerMemo\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentStatus").doesNotExist())
                .andExpect(jsonPath("$.data.managerMemo").doesNotExist());
    }

    @Test
    void chatAccessIsManagedSeparatelyAndVisibleOnlyToJoinedParticipants() throws Exception {
        School school = saveSchool();
        Account manager = saveAccount();
        CoreCrew managerCrew = saveCrew(school);
        makeCrewAdmin(manager, managerCrew);
        EventOrganizerGroup group = saveOrganizerGroup();
        addGroupMembership(group, manager, EventOrganizerGroupRole.EVENT_GROUP_MANAGER);

        Account joinedMember = saveProfiledAccount(school);
        Account outsider = saveProfiledAccount(school);
        Event event = saveEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, false
        );

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "chatUrl", "https://open.kakao.com/o/example",
                                "chatPasscode", " 2468 ",
                                "chatInstructions", " 닉네임을 이름으로 설정해 주세요. "
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").value("https://open.kakao.com/o/example"))
                .andExpect(jsonPath("$.data.chatPasscode").value("2468"))
                .andExpect(jsonPath("$.data.chatInstructions").value("닉네임을 이름으로 설정해 주세요."));

        mockMvc.perform(get("/api/events/{eventId}", event.getId())
                        .header("Authorization", bearer(outsider)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
                .andExpect(jsonPath("$.data.chatPasscode").doesNotExist())
                .andExpect(jsonPath("$.data.chatInstructions").doesNotExist());

        mockMvc.perform(get("/api/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(outsider)))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(outsider))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chatUrl\":\"https://example.com/unauthorized\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(get("/api/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").value("https://open.kakao.com/o/example"))
                .andExpect(jsonPath("$.data.chatPasscode").value("2468"));

        mockMvc.perform(post("/api/events/{eventId}/cancel", event.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chatUrl\":\"http://insecure.example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Chat URL must be a valid HTTPS URL"));

        mockMvc.perform(patch("/api/dashboard/events/{eventId}/chat-access", event.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chatUrl\":\"\",\"chatPasscode\":\"ignored\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
                .andExpect(jsonPath("$.data.chatPasscode").doesNotExist())
                .andExpect(jsonPath("$.data.chatInstructions").doesNotExist());
    }

    @Test
    void certifiedManagersCanFormGroupAndSnapshotCrewsIntoLimitedEvent() throws Exception {
        School firstSchool = saveSchool();
        School secondSchool = saveSchool();
        CoreCrew firstCrew = saveCrew(firstSchool);
        CoreCrew secondCrew = saveCrew(secondSchool);
        Account owner = saveAccount();
        Account invitedManager = saveAccount();
        Account ordinaryMember = saveAccount();
        makeCrewAdmin(owner, firstCrew);
        makeCrewAdmin(invitedManager, secondCrew);
        makeCrewMember(ordinaryMember, firstCrew);

        String groupResponse = mockMvc.perform(post("/api/dashboard/organizer-groups")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Joint Winter Managers"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("Joint Winter Managers"))
                .andReturn().getResponse().getContentAsString();
        long groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong();

        mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userCode", ordinaryMember.getPublicCode(),
                                "role", "EVENT_GROUP_MANAGER"
                        ))))
                .andExpect(status().isForbidden());

        String invitationResponse = mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userCode", invitedManager.getPublicCode(),
                                "role", "EVENT_GROUP_MANAGER"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.invitedCrewId").value(secondCrew.getId()))
                .andReturn().getResponse().getContentAsString();
        long invitationId = objectMapper.readTree(invitationResponse).path("data").path("id").asLong();

        mockMvc.perform(post("/api/dashboard/organizer-group-invitations/{invitationId}/accept", invitationId)
                        .header("Authorization", bearer(invitedManager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.crewId").value(secondCrew.getId()))
                .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_MANAGER"));

        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/crews", groupId)
                        .header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));

        String eventResponse = mockMvc.perform(post("/api/dashboard/events")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Joint Crew Event",
                                "startsAt", LocalDateTime.now().plusDays(3).withNano(0).toString(),
                                "capacity", 20,
                                "kusbfAssociated", false,
                                "visibilityType", "CREW_LIMITED",
                                "joinPolicy", "INSTANT",
                                "organizerGroupId", groupId
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long eventId = objectMapper.readTree(eventResponse).path("data").path("id").asLong();

        assertThat(allowedCrewRepository.findByEventId(eventId))
                .extracting(allowed -> allowed.getCrew().getId())
                .containsExactlyInAnyOrder(firstCrew.getId(), secondCrew.getId());

    }

    @Test
    void ownerCanTransferGroupOwnershipToAnotherManagerAndMemberListShowsNames() throws Exception {
        School ownerSchool = saveSchool();
        School targetSchool = saveSchool();
        CoreCrew ownerCrew = saveCrew(ownerSchool);
        CoreCrew targetCrew = saveCrew(targetSchool);
        Account owner = saveProfiledAccount(ownerSchool);
        Account targetManager = saveProfiledAccount(targetSchool);
        makeCrewAdmin(owner, ownerCrew);
        makeCrewAdmin(targetManager, targetCrew);
        String ownerName = accountProfileRepository.findByAccount(owner).orElseThrow().getDisplayName();
        String targetName = accountProfileRepository.findByAccount(targetManager).orElseThrow().getDisplayName();

        String groupResponse = mockMvc.perform(post("/api/dashboard/organizer-groups")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Transferable Group"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong();

        String invitationResponse = mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userCode", targetManager.getPublicCode(),
                                "role", "EVENT_GROUP_MANAGER"
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long invitationId = objectMapper.readTree(invitationResponse).path("data").path("id").asLong();

        mockMvc.perform(post("/api/dashboard/organizer-group-invitations/{invitationId}/accept", invitationId)
                        .header("Authorization", bearer(targetManager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userName").value(targetName));

        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/members", groupId)
                        .header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.userId == %d)].userName", owner.getId()).value(hasItem(ownerName)))
                .andExpect(jsonPath("$.data[?(@.userId == %d)].userName", targetManager.getId()).value(hasItem(targetName)));

        mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/ownership/transfer", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetAccountId", targetManager.getId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(targetManager.getId()))
                .andExpect(jsonPath("$.data.userName").value(targetName))
                .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_OWNER"));

        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/members", groupId)
                        .header("Authorization", bearer(targetManager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.userId == %d)].role", owner.getId())
                        .value(hasItem("EVENT_GROUP_MANAGER")))
                .andExpect(jsonPath("$.data[?(@.userId == %d)].role", targetManager.getId())
                        .value(hasItem("EVENT_GROUP_OWNER")));

        mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/ownership/transfer", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetAccountId", targetManager.getId()))))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerCanSearchAndAddEligibleManagerDirectly() throws Exception {
        School ownerSchool = saveSchool();
        School targetSchool = saveSchool();
        CoreCrew ownerCrew = saveCrew(ownerSchool);
        CoreCrew targetCrew = saveCrew(targetSchool);
        Account owner = saveProfiledAccount(ownerSchool);
        Account target = saveProfiledAccount(targetSchool);
        makeCrewAdmin(owner, ownerCrew);
        makeCrewAdmin(target, targetCrew);
        when(developerAccess.isDeveloper(owner.getId())).thenReturn(true);
        String targetName = accountProfileRepository.findByAccount(target).orElseThrow().getDisplayName();

        String groupResponse = mockMvc.perform(post("/api/dashboard/organizer-groups")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Direct Add Group"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong();

        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/direct-add-candidates", groupId)
                        .header("Authorization", bearer(owner))
                        .param("query", targetName))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].accountId").value(target.getId()))
                .andExpect(jsonPath("$.data[0].displayName").value(targetName))
                .andExpect(jsonPath("$.data[0].crewId").value(targetCrew.getId()));

        mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/members", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "accountId", target.getId(),
                                "role", "EVENT_GROUP_VIEWER"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.userId").value(target.getId()))
                .andExpect(jsonPath("$.data.crewId").value(targetCrew.getId()))
                .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_VIEWER"));

        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/direct-add-candidates", groupId)
                        .header("Authorization", bearer(owner))
                        .param("query", targetName))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        Account ordinaryOwner = saveProfiledAccount(ownerSchool);
        makeCrewAdmin(ordinaryOwner, ownerCrew);
        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/direct-add-candidates", groupId)
                        .header("Authorization", bearer(ordinaryOwner))
                        .param("query", targetName))
                .andExpect(status().isForbidden());
    }

    @Test
    void captainCanGrantGeneralAdminAndEventManagerIndependently() throws Exception {
        CoreCrew crew = saveCrew(saveSchool());
        Account captain = saveAccount();
        Account member = saveAccount();
        makeCrewRoleWithoutEventManagerAssignment(captain, crew, CrewRole.CREW_CAPTAIN);
        makeCrewRoleWithoutEventManagerAssignment(member, crew, CrewRole.CREW_MEMBER);

        mockMvc.perform(post("/api/crews/{crewId}/managers/{accountId}", crew.getId(), member.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/operations/crews/{crewId}/event-managers", crew.getId())
                        .header("Authorization", bearer(captain))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("accountId", member.getId()))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/operations/crews/{crewId}/members", crew.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.accountId == %d)].crewRole", member.getId())
                        .value(hasItem("CREW_MANAGER")))
                .andExpect(jsonPath("$.data[?(@.accountId == %d)].eventManager", member.getId())
                        .value(hasItem(true)));

        mockMvc.perform(delete("/api/operations/crews/{crewId}/event-managers/{accountId}",
                            crew.getId(), member.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/operations/crews/{crewId}/members", crew.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.accountId == %d)].crewRole", member.getId())
                        .value(hasItem("CREW_MANAGER")))
                .andExpect(jsonPath("$.data[?(@.accountId == %d)].eventManager", member.getId())
                        .value(hasItem(false)));

        mockMvc.perform(post("/api/operations/crews/{crewId}/event-managers", crew.getId())
                        .header("Authorization", bearer(captain))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("accountId", member.getId()))))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/crews/{crewId}/managers/{accountId}", crew.getId(), member.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/operations/crews/{crewId}/members", crew.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.accountId == %d)].crewRole", member.getId())
                        .value(hasItem("CREW_MEMBER")))
                .andExpect(jsonPath("$.data[?(@.accountId == %d)].eventManager", member.getId())
                        .value(hasItem(true)));
    }

    @Test
    void inviteLinkAppliesItsOwnCrewLeaderEligibilityPolicy() throws Exception {
        CoreCrew ownerCrew = saveCrew(saveSchool());
        CoreCrew invitedCrew = saveCrew(saveSchool());
        CoreCrew captainCrew = saveCrew(saveSchool());
        Account owner = saveAccount();
        Account invitedManager = saveAccount();
        Account captain = saveAccount();
        makeCrewAdmin(owner, ownerCrew);
        makeCrewRoleWithoutEventManagerAssignment(
                invitedManager,
                invitedCrew,
                CrewRole.CREW_MANAGER
        );
        makeCrewRoleWithoutEventManagerAssignment(captain, captainCrew, CrewRole.CREW_CAPTAIN);
        eventManagerAssignmentRepository.saveAndFlush(CrewEventManagerAssignment.builder()
                .crew(captainCrew)
                .account(captain)
                .grantedByAccount(captain)
                .build());

        String groupResponse = mockMvc.perform(post("/api/dashboard/organizer-groups")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Policy Based Group"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long groupId = objectMapper.readTree(groupResponse).path("data").path("id").asLong();

        String strictResponse = mockMvc.perform(post(
                            "/api/dashboard/organizer-groups/{groupId}/invite-links", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "role", "EVENT_GROUP_VIEWER",
                                "expiresInHours", 24,
                                "maxUses", 1
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.inviteLink.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        String strictToken = objectMapper.readTree(strictResponse).path("data").path("token").asText();

        mockMvc.perform(post("/api/organizer-group-invite-links/preview")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", strictToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.eligibilityReason")
                        .value("This link requires an assigned event manager"));

        mockMvc.perform(post("/api/organizer-group-invite-links/accept")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", strictToken))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/operations/context")
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissions[?(@ == 'EVENT_GROUPS_CREATE')]").exists())
                .andExpect(jsonPath("$.data.permissions[?(@ == 'PARTIES_CREATE')]").exists());

        mockMvc.perform(get("/api/operations/crews/{crewId}/members", captainCrew.getId())
                        .header("Authorization", bearer(captain)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].crewRole").value("CREW_CAPTAIN"))
                .andExpect(jsonPath("$.data[0].eventManager").value(true));

        mockMvc.perform(post("/api/dashboard/organizer-groups")
                        .header("Authorization", bearer(captain))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Captain Group"))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/organizer-group-invite-links/preview")
                        .header("Authorization", bearer(captain))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", strictToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.eligibilityReason").value("Eligible as an assigned event manager"));

        mockMvc.perform(post("/api/organizer-group-invite-links/accept")
                        .header("Authorization", bearer(captain))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", strictToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.groupId").value(groupId))
                .andExpect(jsonPath("$.data.crewId").value(captainCrew.getId()))
                .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_VIEWER"));

        assertThat(organizerGroupService.canManageParties(captain, groupId)).isFalse();
        mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/invite-links", groupId)
                        .header("Authorization", bearer(captain))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "role", "EVENT_GROUP_MANAGER",
                                "eligibilityPolicy", "ASSIGNED_EVENT_MANAGER_ONLY",
                                "expiresInHours", 24,
                                "maxUses", 1
                        ))))
                .andExpect(status().isForbidden());

        String leaderResponse = mockMvc.perform(post(
                            "/api/dashboard/organizer-groups/{groupId}/invite-links", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "role", "EVENT_GROUP_MANAGER",
                                "eligibilityPolicy", "CREW_LEADERS_OR_EVENT_MANAGERS",
                                "expiresInHours", 168,
                                "maxUses", 1
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String leaderToken = objectMapper.readTree(leaderResponse).path("data").path("token").asText();

        mockMvc.perform(post("/api/organizer-group-invite-links/preview")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", leaderToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true));

        mockMvc.perform(post("/api/organizer-group-invite-links/accept")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", leaderToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.groupId").value(groupId))
                .andExpect(jsonPath("$.data.crewId").value(invitedCrew.getId()))
                .andExpect(jsonPath("$.data.role").value("EVENT_GROUP_MANAGER"));

        mockMvc.perform(post("/api/organizer-group-invite-links/preview")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", leaderToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXHAUSTED"))
                .andExpect(jsonPath("$.data.eligible").value(false));
    }

    @Test
    void kusbfEventRequiresActiveKusbfCrewMembershipRegardlessOfLegacyUserType() throws Exception {
        School school = saveSchool();
        Account unassociatedUser = saveProfiledAccount(school);
        Account crewMember = saveProfiledAccount(school);

        CoreCrew kusbfCrew = saveCrew(school);
        makeCrewMember(crewMember, kusbfCrew);

        EventOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        Event event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN, true);

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(unassociatedUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("KUSBF event requires membership in an active KUSBF-associated crew"));

        mockMvc.perform(post("/api/events/{eventId}/join", event.getId())
                        .header("Authorization", bearer(crewMember)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("JOINED"));
    }

    /**
     * 7. Event creator has no special edit/delete permission unless they are also in the relevant OrganizerGroup or platform admin.
     */
    @Test
    void eventCreatorHasNoSpecialEditDeletePermissionUnlessInOrganizerGroupOrPlatformAdmin() throws Exception {
        Account creator = saveAccount(); // not in the organizer group
        EventOrganizerGroup group = saveOrganizerGroup();
        Event event = saveEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, EventStatus.OPEN);

        // Creator attempts to delete event
        mockMvc.perform(delete("/api/dashboard/events/{eventId}", event.getId())
                        .header("Authorization", bearer(creator)))
                .andExpect(status().isForbidden());

        // Platform admin (who is not in the group either) can edit/delete
        Account admin = savePlatformAdmin();
        mockMvc.perform(delete("/api/dashboard/events/{eventId}", event.getId())
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
    }
}
