package com.boardbuddy.boardbuddyserver.notification.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:notification_api_mockmvc_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
    ]
)
class NotificationApiMockMvcTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var accountRepository: AccountRepository
    @Autowired private lateinit var crewRepository: CoreCrewRepository
    @Autowired private lateinit var membershipRepository: CrewMembershipRepository

    private fun bearer(account: Account): String = "Bearer ${jwtService.generateAccessToken(account.id)}"

    @Test
    fun globalAndCrewNotificationFeedPermissionsAndReadReceiptsWorkEndToEnd() {
        val admin = accountRepository.save(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val captain = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val member = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val outsider = accountRepository.save(Account(status = AccountStatus.ACTIVE))

        val crew = crewRepository.save(
            CoreCrew(
                name = "Notification Crew",
                status = CrewStatus.ACTIVE,
                dailyCapacity = 20,
                capacityLimited = true,
                reservationPeriodLimitDays = 14,
                crewPinHash = "hash",
                crewPin = "1234"
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = captain, role = CrewRole.CREW_CAPTAIN,
                managerAccess = true, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(3)
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = member, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(2)
            )
        )

        mockMvc.perform(get("/api/notifications"))
            .andExpect(status().isUnauthorized)

        val globalPayload = """{"type":"SYSTEM","title":"System Notice","body":"Welcome"}"""
        mockMvc.perform(
            post("/api/admin/notifications")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content(globalPayload)
        ).andExpect(status().isForbidden)

        val globalResult = mockMvc.perform(
            post("/api/admin/notifications")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(globalPayload)
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.audienceType").value("GLOBAL"))
            .andReturn()
        val globalNotificationId = objectMapper.readTree(globalResult.response.contentAsString)
            .path("data").path("id").asLong()

        val crewPayload = """
            {
              "audienceType": "CREW",
              "message": {
                "type": "CREW_NOTICE",
                "title": "Crew Meeting",
                "body": "Tonight at 7PM"
              }
            }
        """.trimIndent()
        val crewResult = mockMvc.perform(
            post("/api/crews/${crew.id}/notifications")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(crewPayload)
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data[0].audienceType").value("CREW"))
            .andReturn()
        val crewNotificationId = objectMapper.readTree(crewResult.response.contentAsString)
            .path("data").get(0).path("id").asLong()

        val invalidAccountTarget = """
            {
              "audienceType": "ACCOUNT",
              "accountIds": [${outsider.id}],
              "message": {
                "type": "DIRECT",
                "title": "Private",
                "body": "Should fail"
              }
            }
        """.trimIndent()
        mockMvc.perform(
            post("/api/crews/${crew.id}/notifications")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidAccountTarget)
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            get("/api/notifications")
                .header("Authorization", bearer(member))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(2))
            .andExpect(jsonPath("$.data.items.length()").value(2))

        mockMvc.perform(
            patch("/api/notifications/$globalNotificationId/read")
                .header("Authorization", bearer(member))
        ).andExpect(status().isOk)

        mockMvc.perform(
            get("/api/notifications")
                .header("Authorization", bearer(member))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(1))

        mockMvc.perform(
            get("/api/notifications")
                .header("Authorization", bearer(outsider))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items.length()").value(1))

        mockMvc.perform(
            patch("/api/notifications/$crewNotificationId/read")
                .header("Authorization", bearer(outsider))
        ).andExpect(status().isForbidden)
    }
}
