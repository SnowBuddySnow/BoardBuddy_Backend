package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.reservation.domain.MemoRevision
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime

interface MemoRevisionRepository : JpaRepository<MemoRevision, Long> {
    fun deleteByNoteId(noteId: Long)
    fun deleteByReservationId(reservationId: Long)

    @Query("""select new com.boardbuddy.boardbuddyserver.reservation.application.RevisionView(
        h.id, coalesce(p.displayName, '운영진'), h.editedAt, h.previousContent, h.newContent)
        from MemoRevision h left join AccountProfile p on p.accountId=h.editorId
        where (h.noteId=:note or h.reservationId=:reservation) and h.editedAt > :since
        order by h.id desc""")
    fun recent(note: Long?, reservation: Long?, since: LocalDateTime): List<RevisionView>
}

data class RevisionView(val id: Long, val editorName: String, val editedAt: LocalDateTime,
                        val previousContent: String?, val newContent: String)

@Component
class MemoHistory(private val revisions: MemoRevisionRepository, private val clock: Clock) {
    fun record(editor: Long, previous: String?, content: String, note: Long? = null, reservation: Long? = null) {
        revisions.save(MemoRevision(note, reservation, editor, previous, content, LocalDateTime.now(clock)))
    }

    fun removeNote(id: Long) = revisions.deleteByNoteId(id)
    fun removeReservation(id: Long) = revisions.deleteByReservationId(id)

    fun list(note: Long? = null, reservation: Long? = null): List<RevisionView> {
        require((note == null) != (reservation == null))
        return revisions.recent(note, reservation, LocalDateTime.now(clock).minusDays(30))
    }
}
