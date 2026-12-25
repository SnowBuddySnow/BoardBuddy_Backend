package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountConsent
import com.boardbuddy.boardbuddyserver.account.domain.AccountConsentKind
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountConsentRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/** The member's 항상 동의 for sharing their phone number with crew managers, with its history. */
@Service
class PhoneSharingConsentService(
    private val profiles: AccountProfileRepository,
    private val consents: AccountConsentRepository,
    private val clock: Clock
) {
    /** Saving the same choice again is not a new consent. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun change(profile: AccountProfile, always: Boolean, documentVersion: String?) {
        if (profile.phoneSharingAlways == always) return
        profile.phoneSharingAlways = always
        consents.save(AccountConsent(accountId = profile.accountId!!, kind = AccountConsentKind.PHONE_SHARING_ALWAYS,
            agreed = always, documentVersion = documentVersion, recordedAt = LocalDateTime.now(clock)))
    }

    /**
     * 항상 동의 lasts until the member withdraws it or leaves the crew, so it must not follow them to the
     * next one. Call it in the transaction that ends the membership. No document version is recorded,
     * because the member was not shown one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun endWithMembership(accountId: Long) {
        profiles.findById(accountId).ifPresent { change(it, always = false, documentVersion = null) }
    }
}
