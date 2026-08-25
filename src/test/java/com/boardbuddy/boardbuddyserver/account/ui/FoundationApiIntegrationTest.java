package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository;
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class FoundationApiIntegrationTest {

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
    private CoreCrewRepository crewRepository;

    @Autowired
    private CrewMembershipRepository crewMembershipRepository;

    @Autowired
    private ReservationDayRepository reservationDayRepository;



    @Autowired
    private SchoolRepository schoolRepository;

    @Autowired
    private SchoolAliasRepository schoolAliasRepository;

    @Autowired
    private SchoolEmailDomainRepository schoolEmailDomainRepository;

    @Autowired
    private FoundationJwtService jwtService;

    @Autowired
    private VerifiedPhoneIdentityRepository verifiedPhoneIdentityRepository;

    @MockitoBean
    private OAuthProviderClient oauthProviderClient;

    @Test
    void accountRequestLifecyclePersistsThroughControllerServiceAndMySql() throws Exception {
        when(oauthProviderClient.fetchUserInfo(SocialLoginProvider.KAKAO, "provider-access-token"))
                .thenReturn(new OAuthProviderUserInfo(
                        SocialLoginProvider.KAKAO,
                        "kakao-api-1",
                        "api@example.com",
                        "https://example.com/p.png"
                ));

        String socialResponse = mockMvc.perform(post("/api/auth/social/kakao")
                        .header("Authorization", bearer("provider-access-token")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_PROFILE"))
                .andExpect(jsonPath("$.data.accountCode").value(org.hamcrest.Matchers.matchesPattern("US-[0-9A-HJKMNP-TV-Z]{8}")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        mockMvc.perform(post("/api/accounts/social")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        JsonNode socialJson = objectMapper.readTree(socialResponse);
        long accountId = socialJson.path("data").path("accountId").asLong();
        String accessToken = socialJson.path("data").path("accessToken").asText();
        Account pendingAccount = accountRepository.findById(accountId).orElseThrow();
        verifiedPhoneIdentityRepository.saveAndFlush(VerifiedPhoneIdentity.builder()
                .account(pendingAccount)
                .normalizedPhoneNumber("+821011112222")
                .verifiedAt(LocalDateTime.now())
                .build());

        String profilePayload = objectMapper.writeValueAsString(Map.of(
                "displayName", "Api Member",
                "email", "member@example.com",
                "gender", "MALE",
                "phoneNumber", "010-1111-2222"
        ));

        String profileResponse = mockMvc.perform(put("/api/accounts/{accountId}/profile", accountId)
                        .header("Authorization", bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(profilePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountId").value(accountId))
                .andExpect(jsonPath("$.data.displayName").value("Api Member"))
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String refreshToken = objectMapper.readTree(profileResponse).path("data").path("refreshToken").asText();
        mockMvc.perform(post("/api/auth/refresh")
                        .header("Authorization", bearer(refreshToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty());

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", bearer(accessToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(accountId))
                .andExpect(jsonPath("$.data.name").value("Api Member"))
                .andExpect(jsonPath("$.data.userType").value("REGULAR"));

        assertThat(accountRepository.findById(accountId)).get()
                .extracting(Account::getStatus)
                .isEqualTo(AccountStatus.ACTIVE);
        assertThat(accountProfileRepository.findById(accountId)).isPresent();
    }

    @Test
    void reservationRequestLifecyclePersistsThroughControllerServiceAndMySql() throws Exception {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        Account waitingAccount = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Api Snow Club")
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(1)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPin("1234")
                .crewPinHash("hash")
                .build());
        crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                .account(account)
                .crew(crew)
                .role(CrewRole.CREW_MEMBER)
                .status(CrewMembershipStatus.ACTIVE)
                .joinedAt(LocalDateTime.now())
                .build());
        crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                .account(waitingAccount)
                .crew(crew)
                .role(CrewRole.CREW_MEMBER)
                .status(CrewMembershipStatus.ACTIVE)
                .joinedAt(LocalDateTime.now())
                .build());

        LocalDate reservationDate = LocalDate.now().plusDays(7);
        String payload = objectMapper.writeValueAsString(Map.of(
                "dates", java.util.List.of(reservationDate.toString())
        ));

        String firstResponse = mockMvc.perform(post("/api/crews/{crewId}/reservations", crew.getId())
                        .header("Authorization", bearer(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.results[0].success").value(true))
                .andExpect(jsonPath("$.data.results[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.results[0].reservationCode").value(org.hamcrest.Matchers.matchesPattern("RS-[0-9A-HJKMNP-TV-Z]{8}")))
                .andReturn()
                .getResponse()
                .getContentAsString();
        long confirmedReservationId = objectMapper.readTree(firstResponse)
                .path("data")
                .path("results")
                .path(0)
                .path("reservationId")
                .asLong();

        mockMvc.perform(get("/api/crews/{crewId}", crew.getId())
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.crewId").value(crew.getId()))
                .andExpect(jsonPath("$.data.crewCode").value(crew.getPublicCode()))
                .andExpect(jsonPath("$.data.role").value("CREW_MEMBER"));

        mockMvc.perform(post("/api/crews/{crewId}/reservations/{reservationId}/teaching",
                        crew.getId(), confirmedReservationId)
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/crews/{crewId}/calendar/my", crew.getId())
                        .queryParam("date", reservationDate.toString())
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.my_reservations[0].reservation_id").value(confirmedReservationId))
                .andExpect(jsonPath("$.data.my_reservations[0].teaching").value(true));

        mockMvc.perform(get("/api/users/me/reservations")
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].reservation_id").value(confirmedReservationId))
                .andExpect(jsonPath("$.data[0].teaching").value(true));

        mockMvc.perform(post("/api/crews/{crewId}/reservations", crew.getId())
                        .header("Authorization", bearer(waitingAccount))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.results[0].success").value(true))
                .andExpect(jsonPath("$.data.results[0].status").value("WAITING"))
                .andExpect(jsonPath("$.data.results[0].waitlistPosition").value(1));

        mockMvc.perform(get("/api/crews/{crewId}/reservations/days/{reservationDate}", crew.getId(), reservationDate)
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.waitingCount").value(1));

        mockMvc.perform(delete("/api/crews/{crewId}/reservations/{reservationId}", crew.getId(), confirmedReservationId)
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));

        mockMvc.perform(get("/api/crews/{crewId}/reservations/days/{reservationDate}", crew.getId(), reservationDate)
                        .header("Authorization", bearer(waitingAccount)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.waitingCount").value(0));

        ReservationDay reservationDay = reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate)
                .orElseThrow();
        assertThat(reservationDay.getBookings().stream().filter(b -> b.getStatus() == ReservationStatus.CONFIRMED).count())
                .isEqualTo(1);
    }

    @Test
    void schoolCatalogSearchesAliasesAndReturnsDomainsAndStableCode() throws Exception {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("Korea Advanced Institute of Science and Technology")
                .build());
        schoolAliasRepository.saveAndFlush(SchoolAlias.builder()
                .school(school)
                .alias("KAIST")
                .normalizedAlias("kaist")
                .build());
        schoolEmailDomainRepository.saveAndFlush(SchoolEmailDomain.builder()
                .school(school)
                .domain("kaist.ac.kr")
                .build());

        mockMvc.perform(get("/api/schools")
                        .queryParam("query", "KAIST")
                        .header("Authorization", bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath(
                        "$.data[?(@.schoolCode == '" + school.getPublicCode() + "')].name"
                ).value(org.hamcrest.Matchers.hasItem(school.getName())))
                .andExpect(jsonPath(
                        "$.data[?(@.schoolCode == '" + school.getPublicCode() + "')].aliases[0]"
                ).value(org.hamcrest.Matchers.hasItem("KAIST")))
                .andExpect(jsonPath(
                        "$.data[?(@.schoolCode == '" + school.getPublicCode() + "')].emailDomains[0]"
                ).value(org.hamcrest.Matchers.hasItem("kaist.ac.kr")));

        assertThat(school.getPublicCode()).matches("SC-[0-9A-HJKMNP-TV-Z]{8}");
    }

    private String bearer(Account account) {
        return bearer(jwtService.generateAccessToken(account.getId()));
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
