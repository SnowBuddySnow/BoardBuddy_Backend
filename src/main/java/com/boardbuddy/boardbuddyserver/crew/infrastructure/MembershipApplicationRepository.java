package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MembershipApplicationRepository extends JpaRepository<MembershipApplication, Long> {
    List<MembershipApplication> findAllByAccountOrderByCreatedAtDesc(Account account);
    List<MembershipApplication> findAllByCrewAndStatusOrderByCreatedAtAsc(
            CoreCrew crew,
            MembershipApplicationStatus status
    );
    Optional<MembershipApplication> findByIdAndAccount(Long id, Account account);
    boolean existsByAccountAndCrewAndStatus(
            Account account,
            CoreCrew crew,
            MembershipApplicationStatus status
    );
}
