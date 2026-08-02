package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.application.SchoolImportService;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/schools")
@RequiredArgsConstructor
public class SchoolController {

    private final SchoolRepository schoolRepository;
    private final SchoolAliasRepository aliasRepository;
    private final SchoolEmailDomainRepository emailDomainRepository;

    @GetMapping
    public ResponseEntity<ApiResponse<List<SchoolResponse>>> list(
            @RequestParam(required = false) String query
    ) {
        String normalizedQuery = query == null || query.isBlank()
                ? null
                : SchoolImportService.normalizeSearch(query);
        Set<Long> aliasMatches = normalizedQuery == null
                ? Set.of()
                : aliasRepository.findAllByNormalizedAliasContaining(normalizedQuery).stream()
                        .map(alias -> alias.getSchool().getId())
                        .collect(java.util.stream.Collectors.toSet());

        List<SchoolResponse> schools = schoolRepository.findAllByActiveTrue().stream()
                .filter(school -> normalizedQuery == null
                        || SchoolImportService.normalizeSearch(school.getName()).contains(normalizedQuery)
                        || school.getPublicCode().equalsIgnoreCase(query.trim())
                        || aliasMatches.contains(school.getId()))
                .sorted(Comparator.comparing(School::getName, String.CASE_INSENSITIVE_ORDER))
                .map(this::toResponse)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Schools retrieved", schools));
    }

    private SchoolResponse toResponse(School school) {
        List<String> aliases = aliasRepository.findAllBySchoolOrderByAliasAsc(school).stream()
                .map(SchoolAlias::getAlias)
                .toList();
        List<String> emailDomains = emailDomainRepository.findAllBySchoolOrderByDomainAsc(school).stream()
                .filter(SchoolEmailDomain::isVerificationEnabled)
                .map(SchoolEmailDomain::getDomain)
                .toList();
        return new SchoolResponse(
                school.getId(),
                school.getPublicCode(),
                school.getName(),
                aliases,
                emailDomains
        );
    }

    public record SchoolResponse(
            Long id,
            String schoolCode,
            String name,
            List<String> aliases,
            List<String> emailDomains
    ) { }
}
