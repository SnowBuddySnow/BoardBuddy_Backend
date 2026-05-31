package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {
}
