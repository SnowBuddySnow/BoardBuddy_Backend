package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.Optional

interface CrewMembershipRepository : JpaRepository<CrewMembership, Long> {
    fun findAllByCrewIdAndStatusOrderByIdAsc(crewId: Long, status: CrewMembershipStatus, pageable: Pageable): List<CrewMembership>

    @Query("""select m from CrewMembership m where m.crew.id = :crewId
        and m.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
        and (:query = '' or exists (select p.accountId from AccountProfile p where p.account.id = m.account.id
            and (lower(p.displayName) like lower(concat('%',:query,'%')) or p.studentNumber like concat('%',:query,'%'))))
        order by m.id asc""")
    fun searchPassMembers(crewId: Long, query: String, pageable: Pageable): org.springframework.data.domain.Page<CrewMembership>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from CrewMembership m where m.crew.id = :crewId and m.account.id = :accountId and m.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE")
    fun lockActiveMember(crewId: Long, accountId: Long): Optional<CrewMembership>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from CrewMembership m where m.crew.id = :crewId and m.account.id in :accountIds and m.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE order by m.id")
    fun lockCaptainTransferMembers(crewId: Long, accountIds: Collection<Long>): List<CrewMembership>

    @Query("select m.account.id from CrewMembership m where m.id = :id and m.crew.id = :crewId")
    fun findAccountIdForMembership(id: Long, crewId: Long): Long?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from CrewMembership m where m.id = :id")
    fun lockMembership(id: Long): Optional<CrewMembership>

    fun existsByAccountAndCrewAndStatus(account: Account, crew: CoreCrew, status: CrewMembershipStatus): Boolean

    fun findByAccountAndCrewAndStatus(account: Account, crew: CoreCrew, status: CrewMembershipStatus): Optional<CrewMembership>

    fun existsByAccountAndStatusAndRoleIn(
        account: Account,
        status: CrewMembershipStatus,
        roles: Collection<CrewRole>
    ): Boolean

    fun findByAccountAndStatus(account: Account, status: CrewMembershipStatus): Optional<CrewMembership>

    fun existsByAccountIdAndStatus(accountId: Long, status: CrewMembershipStatus): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select membership from CrewMembership membership where membership.account = :account and membership.status = :status")
    fun findForCrewJoin(
        @Param("account") account: Account,
        @Param("status") status: CrewMembershipStatus
    ): Optional<CrewMembership>

    fun findAllByAccountIdAndStatus(accountId: Long, status: CrewMembershipStatus): List<CrewMembership>

    fun findAllByAccountIdOrderByCreatedAtAsc(accountId: Long): List<CrewMembership>

    fun findAllByAccountIdInAndStatus(
        accountIds: Collection<Long>,
        status: CrewMembershipStatus
    ): List<CrewMembership>

    fun findAllByCrewAndStatusAndRole(
        crew: CoreCrew,
        status: CrewMembershipStatus,
        role: CrewRole
    ): List<CrewMembership>

    fun findAllByCrewIdAndAccountIdInAndStatus(
        crewId: Long,
        accountIds: Collection<Long>,
        status: CrewMembershipStatus
    ): List<CrewMembership>

    fun findAllByCrewAndStatus(crew: CoreCrew, status: CrewMembershipStatus): List<CrewMembership>

    fun findAllByCrewIdAndStatus(crewId: Long, status: CrewMembershipStatus): List<CrewMembership>

    @Query(
        """
            SELECT DISTINCT membership
            FROM CrewMembership membership
            WHERE membership.status = :membershipStatus
              AND membership.crew.status = :crewStatus
              AND membership.role IN (
                  com.boardbuddy.boardbuddyserver.crew.domain.CrewRole.CREW_CAPTAIN,
                  com.boardbuddy.boardbuddyserver.crew.domain.CrewRole.CREW_MANAGER
              )
              AND NOT EXISTS (
                    SELECT groupMembership.id
                    FROM EventOrganizerGroupMembership groupMembership
                    WHERE groupMembership.eventOrganizerGroup.id = :groupId
                      AND groupMembership.account = membership.account
              )
              AND (
                    LOWER(membership.crew.name) LIKE LOWER(CONCAT('%', :query, '%'))
                    OR EXISTS (
                        SELECT profile.accountId
                        FROM AccountProfile profile
                        WHERE profile.account = membership.account
                          AND LOWER(profile.displayName) LIKE LOWER(CONCAT('%', :query, '%'))
                    )
              )
            ORDER BY membership.id ASC
            """
    )
    fun searchEligibleOrganizerCandidates(
        @Param("groupId") groupId: Long,
        @Param("query") query: String,
        @Param("membershipStatus") membershipStatus: CrewMembershipStatus,
        @Param("crewStatus") crewStatus: CrewStatus,
        pageable: Pageable
    ): List<CrewMembership>

    fun countByCrewAndStatus(crew: CoreCrew, status: CrewMembershipStatus): Long
}
