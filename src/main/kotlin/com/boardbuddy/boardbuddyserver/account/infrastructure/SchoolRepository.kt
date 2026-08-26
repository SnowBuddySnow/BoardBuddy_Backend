package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.School
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface SchoolRepository : JpaRepository<School, Long> {
    fun findByName(name: String): Optional<School>
    fun findByNameIgnoreCase(name: String): Optional<School>
    fun findByPublicCode(publicCode: String): Optional<School>
    fun findByIdAndActiveTrue(id: Long): Optional<School>
    fun findAllByActiveTrue(): List<School>
    fun existsByNameIgnoreCase(name: String): Boolean
}
