package com.boardbuddy.boardbuddyserver.featureflag

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.account.infrastructure.SolapiPhoneVerificationSender
import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class FlagOpsTest {
    @Test fun `SMS switch blocks the paid HTTP request and resumes without a new sender`() {
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/messages/v4/send-many/detail") { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.use { it.readBytes() }
            val body = "{}".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val flags = mock<FeatureFlags>()
        val properties = FoundationAuthProperties().apply {
            phoneVerification.solapi.apply {
                apiKey = "synthetic-key"; apiSecret = "synthetic-secret"; senderNumber = "01000000000"
                apiBaseUrl = "http://127.0.0.1:${server.address.port}"
            }
        }
        try {
            val sender = SolapiPhoneVerificationSender(properties, flags)
            whenever(flags.shouldRun(OpsFlags.SMS_VERIFICATION)).thenReturn(false)
            assertThrows<PhoneVerificationUnavailableException> { sender.sendVerificationCode("+821000000001", "123456") }
            assertThat(calls.get()).isZero()
            whenever(flags.shouldRun(OpsFlags.SMS_VERIFICATION)).thenReturn(true)
            sender.sendVerificationCode("+821000000001", "123456")
            assertThat(calls.get()).isEqualTo(1)
        } finally { server.stop(0) }
    }

    @Test fun `cold snapshot skips operations rather than evaluating ON defaults`() {
        val registry = FlagRegistry(FlagRegistryDocument(listOf(FlagDefinition("worker", FlagKind.OPS)), emptyList()), false)
        FlagSnapshotCache(load = { error("offline") }).use { cache ->
            val flags = FeatureFlags(registry, cache)
            assertThat(flags.shouldRun("worker")).isFalse()
            assertThat(flags.shouldRun("worker")).isFalse()
        }
    }
}
