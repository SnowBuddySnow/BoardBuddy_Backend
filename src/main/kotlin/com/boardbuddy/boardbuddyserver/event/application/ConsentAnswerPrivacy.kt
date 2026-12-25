package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.event.application.EventConsentService.PrivacyLevel
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem

/**
 * One rule for which event answers are private, shared by the response sheet, the roster and both
 * application flows. Original private answers leave the server only through the response sheet's
 * reveal and export, which check the sensitive-data role and log a reason.
 */
internal object ConsentAnswerPrivacy {
    /** Shown in the roster instead of a private answer; never null, so no client reads it as a refusal. */
    const val HIDDEN_ANSWER = "비공개"

    const val SENSITIVE_CONSENT_REQUIRED =
        "건강·식이·접근성 정보를 작성하려면 민감정보 수집·이용에 동의해 주세요. 동의하지 않으면 해당 항목을 비워 주세요."

    private val HEALTH_CATEGORIES =
        setOf(ConsentCategory.MEDICATION_INFORMATION, ConsentCategory.DIETARY_ACCESSIBILITY)

    fun level(item: EventConsentItem): PrivacyLevel = when {
        item.category == ConsentCategory.SENSITIVE_INFORMATION || item.category in HEALTH_CATEGORIES ->
            PrivacyLevel.SENSITIVE
        item.responseType == ConsentResponseType.PHONE ||
            item.responseType == ConsentResponseType.EMAIL ||
            item.category == ConsentCategory.EMERGENCY_CONTACT -> PrivacyLevel.PERSONAL
        else -> PrivacyLevel.GENERAL
    }

    /** The separate consent (PIPA 제23조) itself, as opposed to an answer about someone's health. */
    fun isSensitiveConsent(item: EventConsentItem): Boolean =
        item.category == ConsentCategory.SENSITIVE_INFORMATION && item.responseType == ConsentResponseType.CHECKBOX

    /** Holds a sensitive answer, whether typed or ticked. */
    fun isSensitiveAnswer(item: EventConsentItem): Boolean =
        level(item) == PrivacyLevel.SENSITIVE && !isSensitiveConsent(item) &&
            item.responseType != ConsentResponseType.INFORMATION

    /** Health, dietary and accessibility answers, which the event may take only with [isSensitiveConsent]. */
    fun needsSensitiveConsent(item: EventConsentItem): Boolean =
        item.category in HEALTH_CATEGORIES && item.responseType != ConsentResponseType.INFORMATION

    fun mask(responseType: ConsentResponseType, level: PrivacyLevel, value: String): String? {
        if (level == PrivacyLevel.SENSITIVE) return null
        return when (responseType) {
            ConsentResponseType.EMAIL -> {
                val separator = value.indexOf('@')
                if (separator > 0) value.substring(0, 1) + "•••" + value.substring(separator) else "••••"
            }
            ConsentResponseType.PHONE -> {
                val digits = value.replace(Regex("\\D"), "")
                if (digits.length >= 4) "•••-••••-" + digits.takeLast(4) else "••••"
            }
            else -> "••••"
        }
    }

    /** Whether this holds something to hide: a ticked health box counts, an unanswered item does not. */
    fun isPrivateAnswer(item: EventConsentItem, agreed: Boolean?, responseText: String?): Boolean = when {
        isSensitiveAnswer(item) -> agreed != null || responseText != null
        else -> level(item) != PrivacyLevel.GENERAL && responseText != null
    }

    /** What every roster viewer may see: general answers as they are, private ones hidden. */
    fun rosterSummary(item: EventConsentItem, agreed: Boolean?, responseText: String?): NonMemberEventService.ConsentSummary {
        if (!isPrivateAnswer(item, agreed, responseText)) return NonMemberEventService.ConsentSummary(item.id!!, item.title, agreed, responseText)
        return NonMemberEventService.ConsentSummary(
            consentItemId = item.id!!,
            title = item.title,
            agreed = null,
            responseText = responseText?.let { mask(item.responseType, level(item), it) } ?: HIDDEN_ANSWER,
            masked = true
        )
    }
}
