package com.boardbuddies.boardbuddiesserver.api.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CoreCrew;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewMembership;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewMembershipStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewRole;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationDay;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.School;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountProfileRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.CoreCrewRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.CrewMembershipRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.ReservationBookingRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.ReservationDayRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.SchoolRepository;
import com.boardbuddies.boardbuddiesserver.service.foundation.FoundationJwtService;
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
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class FoundationApiIntegrationTest {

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
    private CoreCrewRepository crewRepository;

    @Autowired
    private CrewMembershipRepository crewMembershipRepository;

    @Autowired
    private ReservationDayRepository reservationDayRepository;

    @Autowired
    private ReservationBookingRepository reservationBookingRepository;

    @Autowired
    private SchoolRepository schoolRepository;

    @Autowired
    private FoundationJwtService jwtService;

    @Test
    void accountRequestLifecyclePersistsThroughControllerServiceAndMySql() throws Exception {
        String socialPayload = objectMapper.writeValueAsString(Map.of(
                "provider", "KAKAO",
                "providerUserId", "kakao-api-1",
                "email", "api@example.com",
                "profileImageUrl", "https://example.com/p.png"
        ));

        String socialResponse = mockMvc.perform(post("/api/accounts/social")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(socialPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_PROFILE"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode socialJson = objectMapper.readTree(socialResponse);
        long accountId = socialJson.path("data").path("accountId").asLong();
        String accessToken = socialJson.path("data").path("accessToken").asText();
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("KAIST")
                .build());

        String profilePayload = objectMapper.writeValueAsString(Map.of(
                "displayName", "Api Member",
                "birthDate", "2000-01-01",
                "schoolId", school.getId(),
                "studentNumber", "API-1",
                "gender", "FEMALE",
                "phoneNumber", "010-1111-2222"
        ));

        mockMvc.perform(put("/api/accounts/{accountId}/profile", accountId)
                        .header("Authorization", bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(profilePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountId").value(accountId))
                .andExpect(jsonPath("$.data.displayName").value("Api Member"));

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
        CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Api Snow Club")
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(1)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPinHash("hash")
                .build());
        crewMembershipRepository.saveAndFlush(CrewMembership.builder()
                .account(account)
                .crew(crew)
                .role(CrewRole.MEMBER)
                .status(CrewMembershipStatus.ACTIVE)
                .joinedAt(LocalDateTime.now())
                .build());

        LocalDate reservationDate = LocalDate.now().plusDays(30);
        String payload = objectMapper.writeValueAsString(Map.of(
                "dates", java.util.List.of(reservationDate.toString())
        ));

        mockMvc.perform(post("/api/crews/{crewId}/reservations", crew.getId())
                        .header("Authorization", bearer(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.results[0].status").value("CONFIRMED"));

        ReservationDay reservationDay = reservationDayRepository.findByCrewAndReservationDate(crew, reservationDate)
                .orElseThrow();
        assertThat(reservationBookingRepository.countByReservationDayAndStatus(reservationDay, ReservationStatus.CONFIRMED))
                .isEqualTo(1);
    }

    private String bearer(Account account) {
        return bearer(jwtService.generateAccessToken(account.getId()));
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
