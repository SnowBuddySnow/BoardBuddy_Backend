package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

@Repository
interface EventOrganizerGroupRepository : JpaRepository<EventOrganizerGroup, Long> {
    fun findAllByPublicCodeNot(publicCode: String): List<EventOrganizerGroup>
    fun findByPublicCode(publicCode: String): EventOrganizerGroup?

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select organizer from EventOrganizerGroup organizer where organizer.publicCode = :publicCode")
    fun findCurrentByPublicCode(publicCode: String): EventOrganizerGroup

    @Modifying
    @Query(value = """
        insert into event_organizer_groups (public_code, name)
        values (:publicCode, 'Crew-hosted events')
        on duplicate key update id = id
    """, nativeQuery = true)
    fun ensureCrewHostReference(publicCode: String)
}
