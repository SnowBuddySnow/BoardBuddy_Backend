package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import jakarta.persistence.*

@Entity
@Table(name = "event_group_assignments", uniqueConstraints = [UniqueConstraint(
    name = "uq_group_assignment_parent_account", columnNames = ["parent_event_id", "account_id"])])
class EventGroupAssignment(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "parent_event_id", nullable = false)
    var parentEvent: Event,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "child_event_id", nullable = false)
    var childEvent: Event,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id", nullable = false)
    var account: Account,
    @Column(name = "placement_locked", nullable = false)
    var placementLocked: Boolean = false
)
