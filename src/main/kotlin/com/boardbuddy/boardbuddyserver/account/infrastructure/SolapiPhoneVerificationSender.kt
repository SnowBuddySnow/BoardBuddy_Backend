package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.util.StringUtils
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.net.http.HttpClient
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
@ConditionalOnProperty(prefix = "boardbuddy.auth.phone-verification.solapi", name = ["enabled"], havingValue = "true")
class SolapiPhoneVerificationSender(
    authProperties: FoundationAuthProperties,
    private val featureFlags: com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
) : PhoneVerificationSender {

    private val log = LoggerFactory.getLogger(javaClass)
    private val client: RestClient
    private val properties: FoundationAuthProperties.Solapi = authProperties.phoneVerification.solapi

    init {
        requireConfigured("SOLAPI_API_KEY", properties.apiKey)
        requireConfigured("SOLAPI_API_SECRET", properties.apiSecret)
        requireConfigured("SOLAPI_SENDER_NUMBER", properties.senderNumber)
        val httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(properties.connectTimeoutSeconds.toLong()))
            .build()
        val requestFactory = JdkClientHttpRequestFactory(httpClient)
        requestFactory.setReadTimeout(Duration.ofSeconds(properties.readTimeoutSeconds.toLong()))
        this.client = RestClient.builder()
            .baseUrl(properties.apiBaseUrl)
            .requestFactory(requestFactory)
            .build()
    }

    override fun sendVerificationCode(normalizedPhoneNumber: String, code: String) {
        if (!featureFlags.shouldRun(com.boardbuddy.boardbuddyserver.featureflag.OpsFlags.SMS_VERIFICATION)) {
            throw PhoneVerificationUnavailableException("Verification message delivery is temporarily unavailable")
        }
        val message = mapOf(
            "to" to toDomesticNumber(normalizedPhoneNumber),
            "from" to digitsOnly(properties.senderNumber!!),
            "text" to "[BoardBuddy] 인증번호는 ${code}입니다.",
            "type" to "SMS",
            "autoTypeDetect" to false
        )
        try {
            val response = client.post()
                .uri("/messages/v4/send-many/detail")
                .header(
                    "Authorization",
                    authorizationHeader(
                        properties.apiKey!!,
                        properties.apiSecret!!,
                        Instant.now(),
                        newSalt()
                    )
                )
                .body(mapOf("messages" to listOf(message)))
                .retrieve()
                .body(SolapiSendResponse::class.java)

            if (response == null) {
                log.error("SOLAPI returned an empty response while sending a verification message")
                throw PhoneVerificationUnavailableException("SOLAPI rejected the verification message")
            }
            if (response.failedMessageList != null && response.failedMessageList.isNotEmpty()) {
                val failure = response.failedMessageList.first()
                log.warn(
                    "SOLAPI rejected verification message: statusCode={}, statusMessage={}",
                    failure.statusCode,
                    failure.statusMessage
                )
                throw PhoneVerificationUnavailableException("SOLAPI rejected the verification message")
            }
        } catch (ex: RestClientException) {
            log.error("SOLAPI request failed: {}", ex.message)
            throw PhoneVerificationUnavailableException("SOLAPI could not send the verification code", ex)
        }
    }

    private data class SolapiSendResponse(val failedMessageList: List<SolapiFailedMessage>? = null)

    private data class SolapiFailedMessage(val statusCode: String?, val statusMessage: String?)

    companion object {
        fun authorizationHeader(apiKey: String, apiSecret: String, now: Instant, salt: String): String {
            val date = now.toString()
            try {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(apiSecret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
                val signature = HexFormat.of().formatHex(
                    mac.doFinal((date + salt).toByteArray(StandardCharsets.UTF_8))
                )
                return "HMAC-SHA256 apiKey=%s, date=%s, salt=%s, signature=%s"
                    .format(apiKey, date, salt, signature)
            } catch (ex: GeneralSecurityException) {
                throw IllegalStateException("HmacSHA256 is unavailable", ex)
            }
        }

        fun toDomesticNumber(normalizedPhoneNumber: String?): String {
            if (normalizedPhoneNumber == null || !normalizedPhoneNumber.matches(Regex("\\+82[17]0\\d{8}"))) {
                throw IllegalArgumentException("A normalized Korean 010 or 070 phone number is required")
            }
            return "0" + normalizedPhoneNumber.substring(3)
        }

        private fun digitsOnly(value: String): String {
            return value.replace(Regex("\\D"), "")
        }

        private fun newSalt(): String {
            return UUID.randomUUID().toString().replace("-", "")
        }

        private fun requireConfigured(name: String, value: String?) {
            if (!StringUtils.hasText(value)) throw IllegalStateException("$name must be configured")
        }
    }
}
