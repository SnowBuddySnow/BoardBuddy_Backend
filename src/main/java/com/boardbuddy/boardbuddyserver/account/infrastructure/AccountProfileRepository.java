package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.Collection;
import java.util.List;

public interface AccountProfileRepository extends JpaRepository<AccountProfile, Long> {

    Optional<AccountProfile> findByAccount(Account account);
    List<AccountProfile> findByAccountIdIn(Collection<Long> accountIds);
}
