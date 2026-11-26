package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import org.springframework.stereotype.Component
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class EventGuestPhoneHash(private val auth: FoundationAuthProperties) {
    fun lookup(normalizedPhone: String): String {
        // Keep lookup stable when the JWT signing secret changes, provided the separately
        // configured PHONE_VERIFICATION_CODE_PEPPER is retained.
        return hmac(auth.phoneVerification.codePepper, "event-guest-phone:$normalizedPhone")
    }

    fun code(challengeId: String, code: String): String =
        hmac("${auth.jwt.secret}:${auth.phoneVerification.codePepper}", "event-guest-code:$challengeId:$code")

    private fun hmac(key: String, value: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        return HexFormat.of().formatHex(mac.doFinal(value.toByteArray()))
    }
}
