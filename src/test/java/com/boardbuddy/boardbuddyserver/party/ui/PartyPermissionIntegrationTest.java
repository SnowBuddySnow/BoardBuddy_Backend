package com.boardbuddy.boardbuddyserver.party.ui;

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewPartyManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewPartyManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.party.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventAllowedCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.party.domain.PartyParticipant;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import com.boardbuddy.boardbuddyserver.party.domain.VisibilityType;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventAllowedCrewRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupCrewRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyParticipantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PartyPermissionIntegrationTest {

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.flyway.enabled", () -> "true");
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
    private CrewPartyManagerAssignmentRepository partyManagerAssignmentRepository;

    @Autowired
    private PartyOrganizerGroupRepository organizerGroupRepository;

    @Autowired
    private PartyOrganizerGroupMembershipRepository groupMembershipRepository;

    @Autowired
    private PartyOrganizerGroupCrewRepository groupCrewRepository;

    @Autowired
    private PartyEventRepository partyEventRepository;

    @Autowired
    private PartyParticipantRepository participantRepository;

    @Autowired
    private PartyEventAllowedCrewRepository allowedCrewRepository;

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
                    .phoneNumber("+8210" + value)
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
            partyManagerAssignmentRepository.saveAndFlush(CrewPartyManagerAssignment.builder()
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

    private PartyOrganizerGroup saveOrganizerGroup() {
        return transactionTemplate.execute(status -> organizerGroupRepository.saveAndFlush(
                PartyOrganizerGroup.builder().name("Group " + nextValue()).build()
        ));
    }

    private void addGroupMembership(PartyOrganizerGroup group, Account account, PartyOrganizerGroupRole role) {
        transactionTemplate.executeWithoutResult(status -> {
            CrewMembership crewMembership = crewMembershipRepository
                    .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                    .orElse(null);
            groupMembershipRepository.saveAndFlush(PartyOrganizerGroupMembership.builder()
                    .partyOrganizerGroup(group)
                    .account(account)
                    .crew(crewMembership == null ? null : crewMembership.getCrew())
                    .role(role)
                    .build());
            if (crewMembership != null && !groupCrewRepository.existsByPartyOrganizerGroupIdAndCrewId(
                    group.getId(), crewMembership.getCrew().getId()
            )) {
                groupCrewRepository.saveAndFlush(PartyOrganizerGroupCrew.builder()
                        .partyOrganizerGroup(group)
                        .crew(crewMembership.getCrew())
                        .build());
            }
        });
    }

    private PartyEvent savePartyEvent(Account creator, PartyOrganizerGroup group, VisibilityType visibility, JoinPolicy joinPolicy, PartyStatus status) {
        return savePartyEvent(creator, group, visibility, joinPolicy, status, false);
    }

    private PartyEvent savePartyEvent(Account creator, PartyOrganizerGroup group, VisibilityType visibility, JoinPolicy joinPolicy, PartyStatus status, boolean kusbfAssociated) {
        return savePartyEvent(creator, group, visibility, joinPolicy, status, kusbfAssociated, null);
    }

    private PartyEvent savePartyEvent(
            Account creator,
            PartyOrganizerGroup group,
            VisibilityType visibility,
            JoinPolicy joinPolicy,
            PartyStatus status,
            boolean kusbfAssociated,
            Integer crewMemberLimit
    ) {
        return transactionTemplate.execute(txStatus -> partyEventRepository.saveAndFlush(PartyEvent.builder()
                .title("Party " + nextValue())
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

    private void allowCrewForParty(PartyEvent party, CoreCrew crew) {
        transactionTemplate.executeWithoutResult(txStatus -> {
            allowedCrewRepository.saveAndFlush(PartyEventAllowedCrew.builder()
                    .partyEvent(party)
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
     * 1. Crew admin cannot edit a party unless they are also in the party's OrganizerGroup.
     */
    @Test
    void crewAdminCannotEditPartyUnlessInOrganizerGroup() throws Exception {
        School school = saveSchool();
        Account crewAdmin = saveProfiledAccount(school);
        CoreCrew crew = saveCrew(school);
        makeCrewAdmin(crewAdmin, crew);

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        PartyEvent party = savePartyEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN);

        // Try to edit party
        String updatePayload = objectMapper.writeValueAsString(Map.of(
                "title", "Updated Title",
                "startsAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                "capacity", 20,
                "visibilityType", "PUBLIC",
                "joinPolicy", "INSTANT"
        ));

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}", party.getId())
                        .header("Authorization", bearer(crewAdmin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isForbidden());
    }

    /**
     * 2. OrganizerGroup editor can create/edit party events for that group.
     */
    @Test
    void organizerGroupEditorCanCreateAndEditParty() throws Exception {
        Account editor = saveAccount();
        CoreCrew editorCrew = saveCrew(saveSchool());
        makeCrewAdmin(editor, editorCrew);
        PartyOrganizerGroup group = saveOrganizerGroup();
        addGroupMembership(group, editor, PartyOrganizerGroupRole.PARTY_GROUP_MANAGER);

        // 2a. Create party
        String createPayload = objectMapper.writeValueAsString(Map.of(
                "title", "Editor Party",
                "startsAt", LocalDateTime.now().plusDays(1).withNano(0).toString(),
                "capacity", 15,
                "visibilityType", "PUBLIC",
                "joinPolicy", "INSTANT",
                "organizerGroupId", group.getId()
        ));

        String response = mockMvc.perform(post("/api/dashboard/parties")
                        .header("Authorization", bearer(editor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.title").value("Editor Party"))
                .andExpect(jsonPath("$.data.planningMode").value("MANAGER_PLANNED"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();

        long partyId = objectMapper.readTree(response).path("data").path("id").asLong();

        // 2b. Edit party
        String updatePayload = objectMapper.writeValueAsString(Map.of(
                "title", "Editor Party Updated",
                "planningMode", "MEMBER_PLANNED",
                "startsAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                "capacity", 25,
                "visibilityType", "PUBLIC",
                "joinPolicy", "INSTANT"
        ));

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}", partyId)
                        .header("Authorization", bearer(editor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Editor Party Updated"))
                .andExpect(jsonPath("$.data.planningMode").value("MEMBER_PLANNED"))
                .andExpect(jsonPath("$.data.capacity").value(25));
    }

    /**
     * 3. Normal crew member can view crew-limited party only if their crew is allowed.
     */
    @Test
    void crewMemberCanViewCrewLimitedPartyOnlyIfCrewAllowed() throws Exception {
        School school = saveSchool();
        Account member = saveProfiledAccount(school);
        CoreCrew crewA = saveCrew(school);
        CoreCrew crewB = saveCrew(school);
        makeCrewMember(member, crewA); // member of Crew A, not Crew B

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        PartyEvent partyLimitedToB = savePartyEvent(creator, group, VisibilityType.CREW_LIMITED, JoinPolicy.INSTANT, PartyStatus.OPEN);
        allowCrewForParty(partyLimitedToB, crewB);

        PartyEvent partyLimitedToA = savePartyEvent(creator, group, VisibilityType.CREW_LIMITED, JoinPolicy.INSTANT, PartyStatus.OPEN);
        allowCrewForParty(partyLimitedToA, crewA);

        // Member attempts to view B-limited party -> Should return 404 (visibility safe response)
        mockMvc.perform(get("/api/parties/{partyId}", partyLimitedToB.getId())
                        .header("Authorization", bearer(member)))
                .andExpect(status().isNotFound());

        // Member attempts to view A-limited party -> Should succeed
        mockMvc.perform(get("/api/parties/{partyId}", partyLimitedToA.getId())
                        .header("Authorization", bearer(member)))
                .andExpect(status().isOk());
    }

    /**
     * 4. Public party is visible to normal users.
     */
    @Test
    void publicPartyIsVisibleToNormalUsers() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        PartyEvent party = savePartyEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN);

        mockMvc.perform(get("/api/parties/{partyId}", party.getId())
                        .header("Authorization", bearer(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value(party.getTitle()));
    }

    /**
     * 5. Closed party cannot be joined.
     */
    @Test
    void closedPartyCannotBeJoined() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        PartyEvent party = savePartyEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.CLOSED);

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(user)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Closed party cannot be joined"));
    }

    /**
     * 6. Approval-required party creates PENDING participant instead of JOINED.
     */
    @Test
    void approvalRequiredPartyCreatesPendingParticipant() throws Exception {
        School school = saveSchool();
        Account user = saveProfiledAccount(school);

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        PartyEvent party = savePartyEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.APPROVAL_REQUIRED, PartyStatus.OPEN);

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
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

        PartyOrganizerGroup group = saveOrganizerGroup();
        PartyEvent party = savePartyEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN, false, 1
        );

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(firstMember)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(secondMember)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Crew member limit exceeded"));

        mockMvc.perform(get("/api/parties/{partyId}", party.getId())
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

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account manager = saveAccount();
        makeCrewAdmin(manager, crew);
        addGroupMembership(group, manager, PartyOrganizerGroupRole.PARTY_GROUP_MANAGER);
        PartyEvent party = savePartyEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.APPROVAL_REQUIRED, PartyStatus.OPEN, false, 1
        );

        for (Account member : List.of(firstMember, secondMember)) {
            mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                            .header("Authorization", bearer(member)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.status").value("PENDING"));
        }

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/participants/{userId}", party.getId(), firstMember.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "JOINED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/participants/{userId}", party.getId(), secondMember.getId())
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
        PartyOrganizerGroup group = saveOrganizerGroup();
        Account manager = saveAccount();
        CoreCrew managerCrew = saveCrew(school);
        makeCrewAdmin(manager, managerCrew);
        addGroupMembership(group, manager, PartyOrganizerGroupRole.PARTY_GROUP_MANAGER);
        PartyEvent party = savePartyEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN, false
        );

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(member)))
                .andExpect(status().isCreated());

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/participants/{userId}/management", party.getId(), member.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "paymentStatus", "PAID",
                                "managerMemo", "입금자명 확인 완료"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.data.managerMemo").value("입금자명 확인 완료"));

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/participants/{userId}/management", party.getId(), member.getId())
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
        PartyOrganizerGroup group = saveOrganizerGroup();
        addGroupMembership(group, manager, PartyOrganizerGroupRole.PARTY_GROUP_MANAGER);

        Account joinedMember = saveProfiledAccount(school);
        Account outsider = saveProfiledAccount(school);
        PartyEvent party = savePartyEvent(
                saveAccount(), group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN, false
        );

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/chat-access", party.getId())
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

        mockMvc.perform(get("/api/parties/{partyId}", party.getId())
                        .header("Authorization", bearer(outsider)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
                .andExpect(jsonPath("$.data.chatPasscode").doesNotExist())
                .andExpect(jsonPath("$.data.chatInstructions").doesNotExist());

        mockMvc.perform(get("/api/parties/{partyId}/chat-access", party.getId())
                        .header("Authorization", bearer(outsider)))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/chat-access", party.getId())
                        .header("Authorization", bearer(outsider))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chatUrl\":\"https://example.com/unauthorized\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(get("/api/parties/{partyId}/chat-access", party.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").value("https://open.kakao.com/o/example"))
                .andExpect(jsonPath("$.data.chatPasscode").value("2468"));

        mockMvc.perform(post("/api/parties/{partyId}/cancel", party.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/parties/{partyId}/chat-access", party.getId())
                        .header("Authorization", bearer(joinedMember)))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/chat-access", party.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chatUrl\":\"http://insecure.example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Chat URL must be a valid HTTPS URL"));

        mockMvc.perform(patch("/api/dashboard/parties/{partyId}/chat-access", party.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chatUrl\":\"\",\"chatPasscode\":\"ignored\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
                .andExpect(jsonPath("$.data.chatPasscode").doesNotExist())
                .andExpect(jsonPath("$.data.chatInstructions").doesNotExist());
    }

    @Test
    void certifiedManagersCanFormGroupAndSnapshotCrewsIntoLimitedParty() throws Exception {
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
                                "userId", ordinaryMember.getId(),
                                "role", "PARTY_GROUP_MANAGER"
                        ))))
                .andExpect(status().isForbidden());

        String invitationResponse = mockMvc.perform(post("/api/dashboard/organizer-groups/{groupId}/invitations", groupId)
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userId", invitedManager.getId(),
                                "role", "PARTY_GROUP_MANAGER"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.invitedCrewId").value(secondCrew.getId()))
                .andReturn().getResponse().getContentAsString();
        long invitationId = objectMapper.readTree(invitationResponse).path("data").path("id").asLong();

        mockMvc.perform(post("/api/dashboard/organizer-group-invitations/{invitationId}/accept", invitationId)
                        .header("Authorization", bearer(invitedManager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.crewId").value(secondCrew.getId()))
                .andExpect(jsonPath("$.data.role").value("PARTY_GROUP_MANAGER"));

        mockMvc.perform(get("/api/dashboard/organizer-groups/{groupId}/crews", groupId)
                        .header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));

        String partyResponse = mockMvc.perform(post("/api/dashboard/parties")
                        .header("Authorization", bearer(invitedManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Joint Crew Party",
                                "startsAt", LocalDateTime.now().plusDays(3).withNano(0).toString(),
                                "capacity", 20,
                                "kusbfAssociated", false,
                                "visibilityType", "CREW_LIMITED",
                                "joinPolicy", "INSTANT",
                                "organizerGroupId", groupId
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long partyId = objectMapper.readTree(partyResponse).path("data").path("id").asLong();

        assertThat(allowedCrewRepository.findByPartyEventId(partyId))
                .extracting(allowed -> allowed.getCrew().getId())
                .containsExactlyInAnyOrder(firstCrew.getId(), secondCrew.getId());

    }

    @Test
    void kusbfPartyRequiresKusbfUserWithActiveKusbfCrew() throws Exception {
        School school = saveSchool();
        Account generalUser = saveProfiledAccount(school);
        Account kusbfUser = transactionTemplate.execute(status -> {
            Account account = accountRepository.saveAndFlush(Account.builder()
                    .status(AccountStatus.ACTIVE)
                    .userType(AccountType.KUSBF)
                    .build());
            accountProfileRepository.saveAndFlush(AccountProfile.builder()
                    .account(account)
                    .displayName("KUSBF User " + nextValue())
                    .gender(ProfileGender.FEMALE)
                    .phoneNumber("+8210" + nextValue())
                    .school(school)
                    .studentNumber("K" + nextValue())
                    .build());
            return account;
        });

        CoreCrew kusbfCrew = saveCrew(school);
        makeCrewMember(kusbfUser, kusbfCrew);

        PartyOrganizerGroup group = saveOrganizerGroup();
        Account creator = saveAccount();
        PartyEvent party = savePartyEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN, true);

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(generalUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("KUSBF party requires a KUSBF account with an active KUSBF crew"));

        mockMvc.perform(post("/api/parties/{partyId}/join", party.getId())
                        .header("Authorization", bearer(kusbfUser)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("JOINED"));
    }

    /**
     * 7. Party creator has no special edit/delete permission unless they are also in the relevant OrganizerGroup or platform admin.
     */
    @Test
    void partyCreatorHasNoSpecialEditDeletePermissionUnlessInOrganizerGroupOrPlatformAdmin() throws Exception {
        Account creator = saveAccount(); // not in the organizer group
        PartyOrganizerGroup group = saveOrganizerGroup();
        PartyEvent party = savePartyEvent(creator, group, VisibilityType.PUBLIC, JoinPolicy.INSTANT, PartyStatus.OPEN);

        // Creator attempts to delete party
        mockMvc.perform(delete("/api/dashboard/parties/{partyId}", party.getId())
                        .header("Authorization", bearer(creator)))
                .andExpect(status().isForbidden());

        // Platform admin (who is not in the group either) can edit/delete
        Account admin = savePlatformAdmin();
        mockMvc.perform(delete("/api/dashboard/parties/{partyId}", party.getId())
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
    }
}
