package com.boardbuddy.boardbuddyserver.account.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.Duration;
import java.net.http.HttpClient;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "boardbuddy.auth.phone-verification.solapi", name = "enabled", havingValue = "true")
@Slf4j
public class SolapiPhoneVerificationSender implements PhoneVerificationSender {
    private final RestClient client;
    private final FoundationAuthProperties.Solapi properties;

    public SolapiPhoneVerificationSender(FoundationAuthProperties authProperties) {
        this.properties = authProperties.getPhoneVerification().getSolapi();
        requireConfigured("SOLAPI_API_KEY", properties.getApiKey());
        requireConfigured("SOLAPI_API_SECRET", properties.getApiSecret());
        requireConfigured("SOLAPI_SENDER_NUMBER", properties.getSenderNumber());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.getConnectTimeoutSeconds()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(properties.getReadTimeoutSeconds()));
        this.client = RestClient.builder()
                .baseUrl(properties.getApiBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public void sendVerificationCode(String normalizedPhoneNumber, String code) {
        Map<String, Object> message = Map.of(
                "to", toDomesticNumber(normalizedPhoneNumber),
                "from", digitsOnly(properties.getSenderNumber()),
                "text", "[BoardBuddy] 인증번호는 " + code + "입니다.",
                "type", "SMS",
                "autoTypeDetect", false
        );
        try {
            SolapiSendResponse response = client.post()
                    .uri("/messages/v4/send-many/detail")
                    .header("Authorization", authorizationHeader(
                            properties.getApiKey(), properties.getApiSecret(), Instant.now(), newSalt()))
                    .body(Map.of("messages", List.of(message)))
                    .retrieve()
                    .body(SolapiSendResponse.class);
            if (response == null) {
                log.error("SOLAPI returned an empty response while sending a verification message");
                throw new PhoneVerificationUnavailableException("SOLAPI rejected the verification message");
            }
            if (response.failedMessageList() != null && !response.failedMessageList().isEmpty()) {
                SolapiFailedMessage failure = response.failedMessageList().getFirst();
                log.warn("SOLAPI rejected verification message: statusCode={}, statusMessage={}",
                        failure.statusCode(), failure.statusMessage());
                throw new PhoneVerificationUnavailableException("SOLAPI rejected the verification message");
            }
        } catch (RestClientException ex) {
            log.error("SOLAPI request failed: {}", ex.getMessage());
            throw new PhoneVerificationUnavailableException("SOLAPI could not send the verification code", ex);
        }
    }

    static String authorizationHeader(String apiKey, String apiSecret, Instant now, String salt) {
        String date = now.toString();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(apiSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = HexFormat.of().formatHex(
                    mac.doFinal((date + salt).getBytes(StandardCharsets.UTF_8)));
            return "HMAC-SHA256 apiKey=%s, date=%s, salt=%s, signature=%s"
                    .formatted(apiKey, date, salt, signature);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable", ex);
        }
    }

    static String toDomesticNumber(String normalizedPhoneNumber) {
        if (normalizedPhoneNumber == null || !normalizedPhoneNumber.matches("\\+8210\\d{8}")) {
            throw new IllegalArgumentException("A normalized Korean mobile number is required");
        }
        return "0" + normalizedPhoneNumber.substring(3);
    }

    private static String digitsOnly(String value) {
        return value.replaceAll("\\D", "");
    }

    private static String newSalt() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static void requireConfigured(String name, String value) {
        if (!StringUtils.hasText(value)) throw new IllegalStateException(name + " must be configured");
    }

    private record SolapiSendResponse(List<SolapiFailedMessage> failedMessageList) { }

    private record SolapiFailedMessage(String statusCode, String statusMessage) { }
}
