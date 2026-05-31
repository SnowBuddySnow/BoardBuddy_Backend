package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.School;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SchoolRepository extends JpaRepository<School, Long> {

    Optional<School> findByName(String name);
}
