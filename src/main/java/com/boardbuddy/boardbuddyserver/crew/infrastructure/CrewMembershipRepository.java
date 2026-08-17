package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CrewMembershipRepository extends JpaRepository<CrewMembership, Long> {

    boolean existsByAccountAndCrewAndStatus(Account account, CoreCrew crew, CrewMembershipStatus status);

    Optional<CrewMembership> findByAccountAndCrewAndStatus(Account account, CoreCrew crew, CrewMembershipStatus status);

    boolean existsByAccountAndStatusAndRoleIn(
            Account account,
            CrewMembershipStatus status,
            Collection<CrewRole> roles
    );

    Optional<CrewMembership> findByAccountAndStatus(Account account, CrewMembershipStatus status);

    List<CrewMembership> findAllByAccount_IdAndStatus(Long accountId, CrewMembershipStatus status);

    List<CrewMembership> findAllByAccount_IdInAndStatus(
            Collection<Long> accountIds, CrewMembershipStatus status
    );

    List<CrewMembership> findAllByCrewAndStatusAndRole(
            CoreCrew crew, CrewMembershipStatus status, CrewRole role
    );

    List<CrewMembership> findAllByCrew_IdAndAccount_IdInAndStatus(
            Long crewId, Collection<Long> accountIds, CrewMembershipStatus status
    );

    List<CrewMembership> findAllByCrewAndStatus(CoreCrew crew, CrewMembershipStatus status);

    @Query("""
            SELECT DISTINCT membership
            FROM CrewMembership membership
            WHERE membership.status = :membershipStatus
              AND membership.crew.status = :crewStatus
              AND (
                    membership.role = :inheritedRole
                    OR EXISTS (
                        SELECT assignment.id
                        FROM CrewEventManagerAssignment assignment
                        WHERE assignment.crew = membership.crew
                          AND assignment.account = membership.account
                    )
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
            """)
    List<CrewMembership> searchEligibleOrganizerCandidates(
            @Param("groupId") Long groupId,
            @Param("query") String query,
            @Param("membershipStatus") CrewMembershipStatus membershipStatus,
            @Param("crewStatus") CrewStatus crewStatus,
            @Param("inheritedRole") CrewRole inheritedRole,
            Pageable pageable
    );

    long countByCrewAndStatus(CoreCrew crew, CrewMembershipStatus status);
}
