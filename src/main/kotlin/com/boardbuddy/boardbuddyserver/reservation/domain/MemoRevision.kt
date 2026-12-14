package com.boardbuddy.boardbuddyserver.reservation.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "manager_memo_revisions")
class MemoRevision(
    val noteId: Long?,
    val reservationId: Long?,
    val editorId: Long?,
    @Column(length = 1000) val previousContent: String?,
    @Column(length = 1000, nullable = false) val newContent: String,
    val editedAt: LocalDateTime,
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null
)
