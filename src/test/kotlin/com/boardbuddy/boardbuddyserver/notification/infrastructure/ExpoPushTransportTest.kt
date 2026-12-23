package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.application.PushDelivery
import com.boardbuddy.boardbuddyserver.notification.application.PushOutbox
import com.boardbuddy.boardbuddyserver.notification.application.PushResult
import com.boardbuddy.boardbuddyserver.notification.application.PushSettings
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.LocalDateTime

class ExpoPushTransportTest {
    private val builder = RestClient.builder().baseUrl("https://expo.invalid")
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val transport = ExpoPushTransport(PushSettings(true, "fixture"), builder.build())

    @Test
    fun bothExplicitEnablementAndAccessTokenAreRequired() {
        val jdbc = mock<JdbcTemplate>()
        val message = NotificationMessage(
            id = 1, type = "UPDATE", senderType = NotificationSenderType.SYSTEM,
            title = "private", body = "private", publishedAt = LocalDateTime.now(),
            channels = linkedSetOf(NotificationChannel.MOBILE_PUSH)
        )
        for (settings in listOf(PushSettings(false, "fixture"), PushSettings(true, " "))) {
            val outbox = PushOutbox(jdbc, settings)
            val disabled = ExpoPushTransport(settings, builder.build())
            outbox.enqueue(message)
            PushDelivery(outbox, disabled, settings, Clock.systemUTC()).drain()
            assertThat(disabled.send("token")).isEqualTo(PushResult.Rejected)
            assertThat(disabled.receipt("ticket")).isEqualTo(PushResult.Rejected)
        }
        verifyNoInteractions(jdbc)
        server.verify()
    }

    @Test
    fun fixedPayloadAndTicketThenReceipt() {
        server.expect(requestTo("https://expo.invalid/send"))
            .andExpect(header("Authorization", "Bearer fixture"))
            .andExpect(content().json(
                """[{"title":"보드버디","body":"새 알림이 있어요.","to":"ExpoPushToken[fixture]",
                    "data":{"route":"notifications"},"channelId":"default","ttl":300}]""", JsonCompareMode.STRICT
            ))
            .andRespond(withSuccess("""{"data":[{"status":"ok","id":"abc-123"}]}""", MediaType.APPLICATION_JSON))
        server.expect(requestTo("https://expo.invalid/getReceipts"))
            .andExpect(content().json("""{"ids":["abc-123"]}""", JsonCompareMode.STRICT))
            .andRespond(withSuccess("""{"data":{"abc-123":{"status":"ok"}}}""", MediaType.APPLICATION_JSON))
        val ticket = transport.send("ExpoPushToken[fixture]") as PushResult.Accepted
        assertThat(ticket.ticket).isEqualTo("abc-123")
        assertThat(transport.receipt(ticket.ticket)).isEqualTo(PushResult.Delivered)
        server.verify()
    }

    @Test
    fun providerErrorsAreBoundedAndNeverEchoed() {
        listOf(HttpStatus.BAD_REQUEST, HttpStatus.TOO_MANY_REQUESTS, HttpStatus.SERVICE_UNAVAILABLE).forEach {
            server.expect(requestTo("https://expo.invalid/send")).andRespond(withStatus(it).body("secret"))
        }
        listOf(
            """{"status":"error","details":{"error":"DeviceNotRegistered"}}""",
            """{"status":"error","details":{"error":"MessageRateExceeded"}}""",
            """{"status":"error","details":{"error":"InvalidCredentials"}}""",
            """{"status":"ok"}"""
        ).forEach {
            server.expect(requestTo("https://expo.invalid/send"))
                .andRespond(withSuccess("""{"data":[$it]}""", MediaType.APPLICATION_JSON))
        }
        server.expect(requestTo("https://expo.invalid/getReceipts"))
            .andRespond(withSuccess("""{"data":{}}""", MediaType.APPLICATION_JSON))
        server.expect(requestTo("https://expo.invalid/getReceipts")).andRespond(
            withSuccess("""{"data":{"a":{"status":"error","details":{"error":"DeviceNotRegistered"}}}}""", MediaType.APPLICATION_JSON)
        )
        assertThat(List(7) { transport.send("token") }).containsExactly(
            PushResult.Rejected, PushResult.Retry, PushResult.Retry, PushResult.Unregistered,
            PushResult.Retry, PushResult.Rejected, PushResult.Rejected
        )
        assertThat(transport.receipt("a")).isEqualTo(PushResult.Retry)
        assertThat(transport.receipt("a")).isEqualTo(PushResult.Unregistered)
        server.verify()
    }
}
