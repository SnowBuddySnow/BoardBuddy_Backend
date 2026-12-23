package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.application.PushResult
import com.boardbuddy.boardbuddyserver.notification.application.PushSettings
import com.boardbuddy.boardbuddyserver.notification.application.PushTransport
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.net.http.HttpClient
import java.time.Duration

@Component
class ExpoPushTransport(
    private val settings: PushSettings,
    private val client: RestClient
) : PushTransport {
    @Autowired
    constructor(settings: PushSettings) : this(
        settings, RestClient.builder()
            .baseUrl("https://exp.host/--/api/v2/push")
            .requestFactory(
                JdkClientHttpRequestFactory(
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
                ).apply { setReadTimeout(Duration.ofSeconds(5)) }
            ).build()
    )

    // Never forward message text, action URLs or identifiers to a lock screen or to Expo.
    override fun send(token: String): PushResult = post(
        "/send",
        listOf(
            mapOf(
                "to" to token, "title" to "보드버디", "body" to "새 알림이 있어요.",
                "data" to mapOf("route" to "notifications"), "channelId" to "default", "ttl" to 300
            )
        )
    )

    override fun receipt(ticket: String): PushResult =
        post("/getReceipts", mapOf("ids" to listOf(ticket)), ticket)

    private fun post(path: String, payload: Any, ticket: String? = null): PushResult {
        if (!settings.active) return PushResult.Rejected
        val data = try {
            client.post().uri(path)
                .headers { it.setBearerAuth(settings.token) }
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(payload).retrieve().body(JsonNode::class.java)?.path("data")
                ?: return rejected()
        } catch (e: RestClientResponseException) {
            return if (e.statusCode.is5xxServerError || e.statusCode.value() == 429) PushResult.Retry else rejected()
        } catch (_: Exception) {
            return PushResult.Retry
        }
        val entry = if (ticket == null) data.path(0) else data.path(ticket)
        if (ticket != null && entry.isMissingNode) return PushResult.Retry
        return when (entry.path("status").asString("")) {
            "ok" -> {
                if (ticket != null) return PushResult.Delivered
                val id = entry.path("id").asString("")
                if (id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) PushResult.Accepted(id) else rejected()
            }
            "error" -> when (entry.path("details").path("error").asString("")) {
                "DeviceNotRegistered" -> PushResult.Unregistered
                "MessageRateExceeded" -> PushResult.Retry
                else -> rejected()
            }
            else -> rejected()
        }
    }

    private fun rejected(): PushResult {
        LoggerFactory.getLogger(javaClass).warn("Expo push request rejected or malformed response")
        return PushResult.Rejected
    }
}
