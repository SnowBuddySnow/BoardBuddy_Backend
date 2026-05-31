package com.boardbuddies.boardbuddiesserver.api.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.Party;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMemberStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyStatus;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.PartyMemberRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.PartyRepository;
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

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
    private PartyRepository partyRepository;

    @Autowired
    private PartyMemberRepository partyMemberRepository;

    @Test
    void partyLifecyclePersistsThroughControllerServiceAndMySql() throws Exception {
        Account host = saveActiveAccount();
        Account member = saveActiveAccount();

        String createPayload = objectMapper.writeValueAsString(Map.of(
                "hostAccountId", host.getId(),
                "title", "Friday Night Ride",
                "description", "Open group session.",
                "startsAt", LocalDateTime.now().plusDays(14).withNano(0).toString(),
                "locationName", "Main Slope",
                "capacity", 10,
                "joinPolicy", "OPEN_JOIN"
        ));

        String createResponse = mockMvc.perform(post("/api/parties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.hostAccountId").value(host.getId()))
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.joinedCount").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode createJson = objectMapper.readTree(createResponse);
        long partyId = createJson.path("data").path("partyId").asLong();
        Party party = partyRepository.findById(partyId).orElseThrow();
        assertThat(partyMemberRepository.countByPartyAndStatus(party, PartyMemberStatus.JOINED))
                .isEqualTo(1);

        String joinPayload = objectMapper.writeValueAsString(Map.of(
                "accountId", member.getId()
        ));
        mockMvc.perform(post("/api/parties/{partyId}/members", partyId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(joinPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.partyId").value(partyId))
                .andExpect(jsonPath("$.data.accountId").value(member.getId()))
                .andExpect(jsonPath("$.data.status").value("JOINED"));

        assertThat(partyMemberRepository.countByPartyAndStatus(party, PartyMemberStatus.JOINED))
                .isEqualTo(2);

        mockMvc.perform(get("/api/parties"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].partyId").value(partyId));

        mockMvc.perform(get("/api/parties/{partyId}", partyId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.partyId").value(partyId))
                .andExpect(jsonPath("$.data.joinedCount").value(2));

        mockMvc.perform(delete("/api/parties/{partyId}/members/me", partyId)
                        .queryParam("accountId", String.valueOf(member.getId())))
                .andExpect(status().isOk());

        assertThat(partyMemberRepository.countByPartyAndStatus(party, PartyMemberStatus.JOINED))
                .isEqualTo(1);

        String cancelPayload = objectMapper.writeValueAsString(Map.of(
                "hostAccountId", host.getId()
        ));
        mockMvc.perform(post("/api/parties/{partyId}/cancel", partyId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cancelPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));

        assertThat(partyRepository.findById(partyId)).get()
                .extracting(Party::getStatus)
                .isEqualTo(PartyStatus.CANCELED);
    }

    private Account saveActiveAccount() {
        return accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
    }
}
