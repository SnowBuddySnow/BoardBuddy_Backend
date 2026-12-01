package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.time.LocalDateTime

interface NotificationMessageRepository : JpaRepository<NotificationMessage, Long> {
    fun findByContextCrewIdAndContextDateOrderByIdDesc(
        contextCrewId: Long,
        contextDate: LocalDate,
        pageable: Pageable
    ): List<NotificationMessage>

    fun findByContextSeasonHouseIdAndContextDateOrderByIdDesc(
        contextSeasonHouseId: Long,
        contextDate: LocalDate,
        pageable: Pageable
    ): List<NotificationMessage>

    @Query(
        """
        select n from NotificationMessage n
        where n.contextDate = :contextDate
          and (n.contextSeasonHouseId = :seasonHouseId or n.contextCrewId = :crewId)
        order by n.id desc
        """
    )
    fun findStayAnnouncementsForCrewOrHouse(
        @Param("seasonHouseId") seasonHouseId: Long,
        @Param("crewId") crewId: Long,
        @Param("contextDate") contextDate: LocalDate,
        pageable: Pageable
    ): List<NotificationMessage>
    @Query(
        value = """
        select distinct n.* from notification_messages n
        where n.published_at <= :now and (n.expires_at is null or n.expires_at > :now)
          and (exists (select 1 from notification_global_targets g where g.notification_id = n.id)
            or exists (select 1 from notification_account_targets a where a.notification_id = n.id and a.account_id = :accountId)
            or exists (select 1 from notification_crew_targets c where c.notification_id = n.id and c.crew_id in :crewIds))
        order by n.published_at desc, n.id desc
        """,
        nativeQuery = true
    )
    fun findVisible(
        @Param("accountId") accountId: Long,
        @Param("crewIds") crewIds: List<Long>,
        @Param("now") now: LocalDateTime,
        pageable: Pageable
    ): List<NotificationMessage>
}
