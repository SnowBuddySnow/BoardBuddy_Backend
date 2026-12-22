package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

class ConsentAnswerPrivacyTest {
    private fun item(category: ConsentCategory, type: ConsentResponseType) = EventConsentItem(
        id = 1L, event = mock(), category = category, title = "문항", content = "내용", contentHash = "a".repeat(64),
        responseType = type, required = false, displayOrder = 0, documentVersion = 1, createdBy = Account(id = 1L)
    )

    private fun roster(category: ConsentCategory, type: ConsentResponseType, agreed: Boolean? = null, text: String? = null) =
        ConsentAnswerPrivacy.rosterSummary(item(category, type), agreed, text)

    @Test
    fun rosterHidesHealthAnswersWhetherTypedOrTicked() {
        listOf(
            roster(ConsentCategory.MEDICATION_INFORMATION, ConsentResponseType.TEXTAREA, text = "천식 약"),
            roster(ConsentCategory.DIETARY_ACCESSIBILITY, ConsentResponseType.TEXT, text = "땅콩 알레르기"),
            roster(ConsentCategory.SENSITIVE_INFORMATION, ConsentResponseType.TEXT, text = "수술 이력"),
            roster(ConsentCategory.MEDICATION_INFORMATION, ConsentResponseType.CHECKBOX, agreed = true)
        ).forEach {
            assertThat(it.masked).isTrue()
            assertThat(it.agreed).isNull()
            assertThat(it.responseText).isEqualTo("비공개")
        }
    }

    @Test
    fun rosterMasksContactDetails() {
        assertThat(roster(ConsentCategory.EMERGENCY_CONTACT, ConsentResponseType.PHONE, text = "010-1234-5678").responseText)
            .isEqualTo("•••-••••-5678")
        assertThat(roster(ConsentCategory.EMERGENCY_CONTACT, ConsentResponseType.TEXT, text = "어머니 010").responseText)
            .isEqualTo("••••")
        assertThat(roster(ConsentCategory.OTHER, ConsentResponseType.EMAIL, text = "rider@example.com").responseText)
            .isEqualTo("r•••@example.com")
    }

    @Test
    fun rosterKeepsGeneralAnswersAndConsentChoices() {
        val level = roster(ConsentCategory.OTHER, ConsentResponseType.TEXT, text = "중급")
        assertThat(level.responseText).isEqualTo("중급")
        assertThat(level.masked).isFalse()
        val consent = roster(ConsentCategory.SENSITIVE_INFORMATION, ConsentResponseType.CHECKBOX, agreed = false)
        assertThat(consent.agreed).isFalse()
        assertThat(consent.masked).isFalse()
        assertThat(roster(ConsentCategory.MEDICATION_INFORMATION, ConsentResponseType.TEXTAREA).masked).isFalse()
    }
}
