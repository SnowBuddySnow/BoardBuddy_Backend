package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.Version
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.math.BigDecimal
import java.time.LocalDateTime

@Entity
@Table(name = "events")
class Event(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, length = 100)
    var title: String,

    @Column(columnDefinition = "TEXT")
    var description: String? = null,

    @Column(name = "activity_type", length = 50)
    var activityType: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "planning_mode", nullable = false, length = 30)
    var planningMode: EventPlanningMode = EventPlanningMode.MANAGER_PLANNED,

    @Column(name = "application_starts_at")
    var applicationStartsAt: LocalDateTime? = null,

    @Column(name = "starts_at", nullable = false)
    var startsAt: LocalDateTime,

    @Column(name = "ends_at")
    var endsAt: LocalDateTime? = null,

    @Column(name = "location_name", length = 200)
    var locationName: String? = null,

    @Column(name = "location_address", length = 500)
    var locationAddress: String? = null,

    @Column(name = "chat_url", length = 1000)
    var chatUrl: String? = null,

    @Column(name = "chat_passcode", length = 100)
    var chatPasscode: String? = null,

    @Column(name = "chat_instructions", length = 1000)
    var chatInstructions: String? = null,

    @Column(nullable = false)
    var capacity: Int,

    @Column(name = "crew_member_limit")
    var crewMemberLimit: Int? = null,

    @Column(name = "consent_window_minutes")
    var consentWindowMinutes: Int? = null,

    @Column(name = "payment_required", nullable = false)
    var paymentRequired: Boolean = false,

    @Column(name = "participation_fee", precision = 12, scale = 2)
    var participationFee: BigDecimal? = null,

    @Column(name = "payment_currency", length = 3)
    var paymentCurrency: String? = null,

    @Column(name = "bank_name", length = 100)
    var bankName: String? = null,

    @Column(name = "bank_account_number", length = 100)
    var bankAccountNumber: String? = null,

    @Column(name = "bank_account_holder", length = 100)
    var bankAccountHolder: String? = null,

    @Column(name = "payment_deadline_at")
    var paymentDeadlineAt: LocalDateTime? = null,

    @Column(name = "payment_instructions", columnDefinition = "TEXT")
    var paymentInstructions: String? = null,

    @Column(name = "refund_policy", columnDefinition = "TEXT")
    var refundPolicy: String? = null,

    @Column(name = "is_kusbf_associated", nullable = false)
    var kusbfAssociated: Boolean = true,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: EventStatus = EventStatus.DRAFT,

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility_type", nullable = false, length = 20)
    var visibilityType: VisibilityType,

    @Enumerated(EnumType.STRING)
    @Column(name = "join_policy", nullable = false, length = 20)
    var joinPolicy: JoinPolicy,

    @Column(name = "created_by_user_id", nullable = false)
    var createdByUserId: Long,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organizer_group_id", nullable = false)
    var organizerGroup: EventOrganizerGroup,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "host_crew_id")
    var hostCrew: CoreCrew? = null,

    @Column(name = "show_on_season_calendar", nullable = false)
    var showOnSeasonCalendar: Boolean = false,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_event_id")
    var parentEvent: Event? = null,

    @Column(name = "capacity_limited", nullable = false)
    var capacityLimited: Boolean = true,

    @Column(name = "groupize_enabled", nullable = false)
    var groupizeEnabled: Boolean = false,

    @Column(name = "groupize_revision", nullable = false)
    var groupizeRevision: Long = 0,

    @Column(name = "allow_non_member_applications", nullable = false)
    var allowNonMemberApplications: Boolean = false,

    @Version
    @Column(nullable = false)
    var version: Long? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    val legacyOrganizerGroup: EventOrganizerGroup?
        get() = organizerGroup.takeUnless { it.crewHosted }

    val resolvedHostCrew: CoreCrew?
        get() = if (organizerGroup.crewHosted && parentEvent != null) parentEvent?.hostCrew else hostCrew

    fun update(
        title: String,
        description: String?,
        activityType: String?,
        planningMode: EventPlanningMode,
        applicationStartsAt: LocalDateTime?,
        startsAt: LocalDateTime,
        endsAt: LocalDateTime?,
        locationName: String?,
        locationAddress: String?,
        capacity: Int,
        crewMemberLimit: Int?,
        kusbfAssociated: Boolean,
        visibilityType: VisibilityType,
        joinPolicy: JoinPolicy,
        organizerGroup: EventOrganizerGroup
    ) {
        this.title = title
        this.description = description
        this.activityType = activityType
        this.planningMode = planningMode
        this.applicationStartsAt = applicationStartsAt
        this.startsAt = startsAt
        this.endsAt = endsAt
        this.locationName = locationName
        this.locationAddress = locationAddress
        this.capacity = capacity
        this.crewMemberLimit = crewMemberLimit
        this.kusbfAssociated = kusbfAssociated
        this.visibilityType = visibilityType
        this.joinPolicy = joinPolicy
        this.organizerGroup = organizerGroup
    }

    fun isKusbfAssociated(): Boolean {
        return this.kusbfAssociated
    }

    fun updateChatAccess(chatUrl: String?, chatPasscode: String?, chatInstructions: String?) {
        this.chatUrl = chatUrl
        this.chatPasscode = chatPasscode
        this.chatInstructions = chatInstructions
    }

    fun updateConsentWindowMinutes(consentWindowMinutes: Int?) {
        this.consentWindowMinutes = consentWindowMinutes
    }

    fun isPaymentRequired(): Boolean {
        return this.paymentRequired
    }

    fun updatePaymentPolicy(
        paymentRequired: Boolean,
        participationFee: BigDecimal?,
        paymentCurrency: String?,
        bankName: String?,
        bankAccountNumber: String?,
        bankAccountHolder: String?,
        paymentDeadlineAt: LocalDateTime?,
        paymentInstructions: String?,
        refundPolicy: String?
    ) {
        this.paymentRequired = paymentRequired
        this.participationFee = participationFee
        this.paymentCurrency = paymentCurrency
        this.bankName = bankName
        this.bankAccountNumber = bankAccountNumber
        this.bankAccountHolder = bankAccountHolder
        this.paymentDeadlineAt = paymentDeadlineAt
        this.paymentInstructions = paymentInstructions
        this.refundPolicy = refundPolicy
    }

    fun updateRefundPolicy(refundPolicy: String?) {
        this.refundPolicy = refundPolicy
    }

    override fun publicCodePrefix(): String {
        return "EV"
    }
}
