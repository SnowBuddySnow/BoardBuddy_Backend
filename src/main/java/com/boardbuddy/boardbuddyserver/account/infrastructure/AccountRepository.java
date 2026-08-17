package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AccountRepository extends JpaRepository<Account, Long> {
    Optional<Account> findByPublicCode(String publicCode);

    @Query("""
            select account
            from Account account
            left join AccountProfile profile on profile.account = account
            where lower(account.publicCode) like lower(concat('%', :query, '%'))
               or lower(profile.displayName) like lower(concat('%', :query, '%'))
            order by account.createdAt desc, account.id desc
            """)
    List<Account> searchForAdministration(@Param("query") String query, Pageable pageable);
}
