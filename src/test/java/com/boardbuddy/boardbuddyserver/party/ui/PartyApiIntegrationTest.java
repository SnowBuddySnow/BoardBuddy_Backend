package com.boardbuddy.boardbuddyserver.party.ui;

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventStatus;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.RestrictionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PartyApiIntegrationTest {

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
    private PartyEventRepository partyEventRepository;

    @Autowired
    private RestrictionRepository restrictionRepository;

    @Autowired
    private FoundationJwtService jwtService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Test
    void partyEventLifecyclePersistsThroughControllerServiceAndMySql() throws Exception {
        Account manager = saveManager();
        Account member = saveProfiledAccount(saveSchool("API Member School"));
        Account outsider = saveProfiledAccount(saveSchool("API Outsider School"));

        String createPayload = objectMapper.writeValueAsString(Map.of(
                "title", "Friday Cross School Hangout",
                "description", "Manager organized groups.",
                "startsAt", LocalDateTime.now().plusDays(14).withNano(0).toString(),
                "locationName", "Main Slope",
                "groupCapacity", 10,
                "contactType", "KAKAO_OPEN_CHAT",
                "contactValue", "https://open.kakao.com/o/api",
                "contactNote", "Use the open chat after joining"
        ));

        String createResponse = mockMvc.perform(post("/api/party-events")
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.managerAccountId").value(manager.getId()))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.joinedCount").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        long eventId = objectMapper.readTree(createResponse).path("data").path("eventId").asLong();

        mockMvc.perform(post("/api/party-events/{eventId}/open", eventId)
                        .header("Authorization", bearer(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.joinedCount").value(0));

        PartyEvent opened = partyEventRepository.findWithGroupsById(eventId).orElseThrow();
        assertThat(opened.getStatus()).isEqualTo(PartyEventStatus.OPEN);
        assertThat(opened.joinedCount()).isZero();

        mockMvc.perform(get("/api/party-events/{eventId}/contact", eventId)
                        .header("Authorization", bearer(outsider)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/party-events/{eventId}/join", eventId)
                        .header("Authorization", bearer(member)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.eventId").value(eventId))
                .andExpect(jsonPath("$.data.accountId").value(member.getId()))
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        mockMvc.perform(get("/api/party-events/{eventId}/contact", eventId)
                        .header("Authorization", bearer(member)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value("KAKAO_OPEN_CHAT"))
                .andExpect(jsonPath("$.data.value").value("https://open.kakao.com/o/api"));

        mockMvc.perform(post("/api/party-events/{eventId}/members/{targetAccountId}/attendance", eventId, member.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "status", "NO_SHOW",
                                "note", "missed"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NO_SHOW"));

        assertThat(restrictionRepository.findAll()).hasSize(1);
    }

    @Test
    void restrictedMemberCannotJoinAnotherPartyEvent() throws Exception {
        Account manager = saveManager();
        Account member = saveProfiledAccount(saveSchool("Restricted School"));
        long firstEventId = createAndOpenEvent(manager, LocalDateTime.now().plusDays(20));
        long secondEventId = createAndOpenEvent(manager, LocalDateTime.now().plusDays(22));

        mockMvc.perform(post("/api/party-events/{eventId}/join", firstEventId)
                        .header("Authorization", bearer(member)))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/party-events/{eventId}/members/{targetAccountId}/attendance", firstEventId, member.getId())
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "status", "NO_SHOW",
                                "note", "missed"
                        ))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/party-events/{eventId}/join", secondEventId)
                        .header("Authorization", bearer(member)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Account is restricted from joining party events"));
    }

    @Test
    void partyEventEndpointsRejectUnauthenticatedAndNonManagerRequests() throws Exception {
        Account nonManager = saveProfiledAccount(saveSchool("Non Manager School"));
        String createPayload = objectMapper.writeValueAsString(Map.of(
                "title", "No Auth",
                "startsAt", LocalDateTime.now().plusDays(14).withNano(0).toString(),
                "locationName", "Main Slope"
        ));

        mockMvc.perform(post("/api/party-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        mockMvc.perform(post("/api/party-events")
                        .header("Authorization", bearer(nonManager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Only school or crew managers can manage party events"));
    }

    private long createAndOpenEvent(Account manager, LocalDateTime startsAt) throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "title", "Restriction Event " + nextValue(),
                "startsAt", startsAt.withNano(0).toString(),
                "locationName", "Main Slope"
        ));
        String response = mockMvc.perform(post("/api/party-events")
                        .header("Authorization", bearer(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode json = objectMapper.readTree(response);
        long eventId = json.path("data").path("eventId").asLong();

        mockMvc.perform(post("/api/party-events/{eventId}/open", eventId)
                        .header("Authorization", bearer(manager)))
                .andExpect(status().isOk());
        return eventId;
    }

    private Account saveManager() {
        School school = saveSchool("API Manager School");
        Account manager = saveProfiledAccount(school);
        transactionTemplate.executeWithoutResult(status -> {
            Account managerReference = accountRepository.getReferenceById(manager.getId());
            School schoolReference = schoolRepository.getReferenceById(school.getId());
            CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                    .name("API Manager Crew " + nextValue())
                    .affiliatedSchool(schoolReference)
                    .status(CrewStatus.ACTIVE)
                    .dailyCapacity(10)
                    .capacityLimited(true)
                    .reservationPeriodLimitDays(7)
                    .crewPinHash("hash")
                    .build());
            crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                    .account(managerReference)
                    .crew(crew)
                    .role(CrewRole.MANAGER)
                    .status(CrewMembershipStatus.ACTIVE)
                    .joinedAt(LocalDateTime.now())
                    .build());
        });
        return manager;
    }

    private Account saveProfiledAccount(School school) {
        return transactionTemplate.execute(status -> {
            Account account = accountRepository.saveAndFlush(Account.builder()
                    .status(AccountStatus.ACTIVE)
                    .build());
            int value = nextValue();
            accountProfileRepository.saveAndFlush(AccountProfile.builder()
                    .account(account)
                    .displayName("API Member " + value)
                    .school(schoolRepository.getReferenceById(school.getId()))
                    .studentNumber("API-" + value)
                    .build());
            return account;
        });
    }

    private School saveSchool(String name) {
        return transactionTemplate.execute(status -> schoolRepository.saveAndFlush(School.builder()
                .name(name + " " + nextValue())
                .build()));
    }

    private String bearer(Account account) {
        return "Bearer " + jwtService.generateAccessToken(account.getId());
    }

    private static int nextValue() {
        return SEQUENCE.incrementAndGet();
    }
}
