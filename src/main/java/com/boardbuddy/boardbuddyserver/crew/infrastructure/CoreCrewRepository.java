package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CoreCrewRepository extends JpaRepository<CoreCrew, Long> {
}
