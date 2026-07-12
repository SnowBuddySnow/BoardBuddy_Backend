package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.event.domain.AttendanceRecord;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AttendanceRecordRepository extends JpaRepository<AttendanceRecord, Long> {

    Optional<AttendanceRecord> findByEventAndAccount(Event event, Account account);
}
