package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header

/** Explicit emergency hold settings, real security stack/MySQL, synthetic accounts only. */
@SpringBootTest(properties = ["boardbuddy.features.season-house-reservations-enabled=false"])
@AutoConfigureMockMvc
class SeasonHouseAvailabilityIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("season_hold")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        @JvmStatic @AfterAll fun stopDatabase() = mysql.close()
    }
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var jwt: FoundationJwtService

    private val paths = listOf(
        "/api/crews/1/reservations", "/api/crews/1/reservations/2",
        "/api/crews/1/reservations/2/management", "/api/crews/1/reservations/2/teaching",
        "/api/crews/1/reservations/days", "/api/crews/1/reservations/days/prepare",
        "/api/crews/1/reservations/days/2026-12-15", "/api/crews/1/calendar",
        "/api/crews/1/calendar/my", "/api/crews/1/usage-statistics",
        "/api/users/me/reservations", "/api/guests", "/api/guests/2", "/api/reservations/2"
    )

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun everyReservationSurfaceIsDeniedForMembersAndPlatformAdmins(admin: Boolean) {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = admin))
        val token = "Bearer ${jwt.generateAccessToken(account.id!!)}"
        for (path in paths) for (method in listOf(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            mvc.perform(request(method, path).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden).andExpect(jsonPath("$.message").value("Access is not available"))
        }
        // The feature hold must not turn into an event/profile outage.
        mvc.perform(get("/api/events").header("Authorization", token)).andExpect(status().isOk)
        mvc.perform(get("/api/users/me").header("Authorization", token)).andExpect(status().isOk)
    }

    @Test
    fun anonymousReservationRequestsRemainUnauthenticated() {
        for (path in paths) mvc.perform(get(path)).andExpect(status().isUnauthorized)
    }

    @Test
    fun legitimateCorsPreflightStillWorksButCannotAuthorizeAReservation() {
        mvc.perform(options("/api/crews/1/reservations")
            .header("Origin", "http://localhost:5173")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "Authorization, Content-Type"))
            .andExpect(status().isOk)
            .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
        mvc.perform(options("/api/crews/1/reservations")
            .header("Origin", "https://untrusted.example")
            .header("Access-Control-Request-Method", "POST"))
            .andExpect(status().isForbidden)
    }
}
