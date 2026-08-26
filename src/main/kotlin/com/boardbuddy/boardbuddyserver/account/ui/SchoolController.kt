package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.SchoolImportService
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.Comparator

@RestController
@RequestMapping("/api/schools")
class SchoolController(
    private val schoolRepository: SchoolRepository,
    private val aliasRepository: SchoolAliasRepository,
    private val emailDomainRepository: SchoolEmailDomainRepository
) {

    @GetMapping
    fun list(
        @RequestParam(required = false) query: String?
    ): ResponseEntity<ApiResponse<List<SchoolResponse>>> {
        val normalizedQuery = if (query.isNullOrBlank()) {
            null
        } else {
            SchoolImportService.normalizeSearch(query)
        }
        val aliasMatches = if (normalizedQuery == null) {
            setOf()
        } else {
            aliasRepository.findAllByNormalizedAliasContaining(normalizedQuery).map { it.school.id!! }.toSet()
        }

        val schools = schoolRepository.findAllByActiveTrue().stream()
            .filter { school ->
                normalizedQuery == null ||
                    SchoolImportService.normalizeSearch(school.name).contains(normalizedQuery) ||
                    school.publicCode.equals(query?.trim(), ignoreCase = true) ||
                    aliasMatches.contains(school.id)
            }
            .sorted(Comparator.comparing(School::name, String.CASE_INSENSITIVE_ORDER))
            .map { toResponse(it) }
            .toList()
        return ResponseEntity.ok(ApiResponse.success(200, "Schools retrieved", schools))
    }

    private fun toResponse(school: School): SchoolResponse {
        val aliases = aliasRepository.findAllBySchoolOrderByAliasAsc(school).map { it.alias }
        val emailDomains = emailDomainRepository.findAllBySchoolOrderByDomainAsc(school)
            .filter { it.verificationEnabled }
            .map { it.domain }
        return SchoolResponse(
            school.id,
            school.publicCode ?: "",
            school.name,
            aliases,
            emailDomains
        )
    }

    data class SchoolResponse(
        val id: Long?,
        val schoolCode: String,
        val name: String,
        val aliases: List<String>,
        val emailDomains: List<String>
    )
}
