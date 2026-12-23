package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

enum class AccountConsentKind(
    /** Asked on the sign-up form, where every one of them is required. */
    val signup: Boolean
) {
    TERMS_OF_SERVICE(true),
    PRIVACY_COLLECTION(true),
    THIRD_PARTY_PROVISION(true),
    AGE_OVER_14(true),
    PHONE_SHARING_ALWAYS(false)
}

/**
 * One consent or withdrawal by a member. Rows are only ever added, so the latest row of a kind is the
 * current choice and the earlier ones show what was agreed to, in which version, and when.
 */
@Entity
@Table(name = "account_consents")
class AccountConsent(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "account_id", nullable = false, updatable = false)
    val accountId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    val kind: AccountConsentKind,

    @Column(nullable = false, updatable = false)
    val agreed: Boolean,

    /** Effective date of the document shown (YYYY-MM-DD); null when the screen did not say. */
    @Column(name = "document_version", length = 20, updatable = false)
    val documentVersion: String? = null,

    @Column(name = "recorded_at", nullable = false, updatable = false)
    val recordedAt: LocalDateTime
)
