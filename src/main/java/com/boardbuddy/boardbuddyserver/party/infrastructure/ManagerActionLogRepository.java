package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.ManagerActionLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ManagerActionLogRepository extends JpaRepository<ManagerActionLog, Long> {
}
