package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {
}
