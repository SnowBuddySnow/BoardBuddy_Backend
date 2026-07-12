package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import org.springframework.data.jpa.repository.JpaRepository;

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

    boolean existsByAccountAndStatusAndCrew_KusbfAssociated(
            Account account,
            CrewMembershipStatus status,
            Boolean kusbfAssociated
    );

    Optional<CrewMembership> findByAccountAndStatus(Account account, CrewMembershipStatus status);

    List<CrewMembership> findAllByAccount_IdAndStatus(Long accountId, CrewMembershipStatus status);

    List<CrewMembership> findAllByCrew_IdAndAccount_IdInAndStatus(
            Long crewId, Collection<Long> accountIds, CrewMembershipStatus status
    );

    List<CrewMembership> findAllByCrewAndStatus(CoreCrew crew, CrewMembershipStatus status);
}
