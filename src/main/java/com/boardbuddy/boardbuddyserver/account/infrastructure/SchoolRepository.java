package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SchoolRepository extends JpaRepository<School, Long> {

    Optional<School> findByName(String name);
    Optional<School> findByNameIgnoreCase(String name);
    Optional<School> findByPublicCode(String publicCode);
    Optional<School> findByIdAndActiveTrue(Long id);
    List<School> findAllByActiveTrue();

    boolean existsByNameIgnoreCase(String name);
}
