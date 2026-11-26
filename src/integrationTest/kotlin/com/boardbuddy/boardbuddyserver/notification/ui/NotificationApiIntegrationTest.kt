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
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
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
class NotificationApiIntegrationTest {

    companion object {
        private val mysql = IntegrationMySql("notifications")

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) {
            mysql.register(registry)
        }

        @JvmStatic
        @AfterAll
        fun closeMysql() {
            mysql.close()
        }
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var accountRepository: AccountRepository
    @Autowired private lateinit var crewRepository: CoreCrewRepository
    @Autowired private lateinit var membershipRepository: CrewMembershipRepository

    private fun bearer(account: Account): String = "Bearer ${jwtService.generateAccessToken(account.id)}"

    @Test
    fun notificationsVisibilityAndReadReceiptsWorkAgainstMysqlSchema() {
        val admin = accountRepository.save(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val captain = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val member = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        val outsider = accountRepository.save(Account(status = AccountStatus.ACTIVE))

        val crew = crewRepository.save(
            CoreCrew(
                name = "MySQL Notification Crew",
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
                managerAccess = true, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(2)
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = member, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(1)
            )
        )

        val globalRes = mockMvc.perform(
            post("/api/admin/notifications")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"type":"SYSTEM","title":"MySQL Notice","body":"Live schema check"}""")
        ).andExpect(status().isCreated).andReturn()
        val globalId = objectMapper.readTree(globalRes.response.contentAsString).path("data").path("id").asLong()

        val crewRes = mockMvc.perform(
            post("/api/crews/${crew.id}/notifications")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"audienceType":"CREW","message":{"type":"CREW_NOTICE","title":"Crew Only","body":"Secret"}}""")
        ).andExpect(status().isCreated).andReturn()
        val crewNotifId = objectMapper.readTree(crewRes.response.contentAsString).path("data").get(0).path("id").asLong()

        mockMvc.perform(get("/api/notifications").header("Authorization", bearer(member)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(2))

        mockMvc.perform(patch("/api/notifications/$globalId/read").header("Authorization", bearer(member)))
            .andExpect(status().isOk)

        mockMvc.perform(get("/api/notifications").header("Authorization", bearer(member)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(1))

        mockMvc.perform(patch("/api/notifications/$crewNotifId/read").header("Authorization", bearer(outsider)))
            .andExpect(status().isForbidden)
    }
}
