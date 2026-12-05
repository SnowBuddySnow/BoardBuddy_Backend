package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.SolapiPhoneVerificationSender
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource

class PhoneNumberSupportTest {
    @ParameterizedTest
    @CsvSource(
        "01012345678, +821012345678, 01012345678",
        "010-1234-5678, +821012345678, 01012345678",
        "+82 10-1234-5678, +821012345678, 01012345678",
        "07012345678, +827012345678, 07012345678",
        "070-1234-5678, +827012345678, 07012345678",
        "+82 70-1234-5678, +827012345678, 07012345678",
    )
    fun supportsDomesticAndInternationalPhoneNumbers(raw: String, normalized: String, domestic: String) {
        assertThat(PhoneVerificationService.normalizeKoreanMobile(raw)).isEqualTo(normalized)
        assertThat(SolapiPhoneVerificationSender.toDomesticNumber(normalized)).isEqualTo(domestic)
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = ["0212345678", "01112345678", "05012345678", "0701234567", "070123456789", "0101234567"])
    fun rejectsUnsupportedPrefixesAndLengths(raw: String?) {
        assertThatThrownBy { PhoneVerificationService.normalizeKoreanMobile(raw) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = ["+821112345678", "+825012345678", "+82701234567", "+8270123456789", "07012345678"])
    fun senderRejectsUnsupportedOrUnnormalizedNumbers(raw: String?) {
        assertThatThrownBy { SolapiPhoneVerificationSender.toDomesticNumber(raw) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
