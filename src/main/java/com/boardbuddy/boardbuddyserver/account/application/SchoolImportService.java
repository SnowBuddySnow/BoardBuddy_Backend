package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAliasType;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolExternalIdentifier;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolExternalIdentifierRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.IDN;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class SchoolImportService {

    private static final Pattern PUBLIC_CODE = Pattern.compile("SC-[0-9A-HJKMNP-TV-Z]{8}");
    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$"
    );

    private final SchoolRepository schoolRepository;
    private final SchoolAliasRepository aliasRepository;
    private final SchoolEmailDomainRepository emailDomainRepository;
    private final SchoolExternalIdentifierRepository externalIdentifierRepository;
    private final SchoolManagementDeveloperAccess developerAccess;

    @Value("${boardbuddy.school-management.import-enabled:false}")
    private boolean importEnabled;

    @Transactional
    public ImportResult importSchools(Long accountId, List<SchoolInput> inputs, boolean dryRun) {
        requireAccess(accountId);
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("At least one school is required");
        }
        if (inputs.size() > 500) {
            throw new IllegalArgumentException("A school import is limited to 500 schools");
        }

        List<PreparedSchool> prepared = prepare(inputs);
        List<SchoolResult> results = new ArrayList<>();
        for (PreparedSchool input : prepared) {
            School existing = resolveExisting(input);
            String action = existing == null ? "CREATE" : hasChanges(existing, input) ? "UPDATE" : "UNCHANGED";
            if (dryRun) {
                results.add(new SchoolResult(
                        existing == null ? null : existing.getPublicCode(),
                        input.name(),
                        action,
                        input.aliases(),
                        input.emailDomains(),
                        input.externalIdentifiers()
                ));
                continue;
            }

            School school = existing;
            if (school == null) {
                school = schoolRepository.saveAndFlush(School.builder()
                        .name(input.name())
                        .active(input.active())
                        .build());
            } else {
                school.update(input.name(), input.active());
                schoolRepository.saveAndFlush(school);
                replaceHelpers(school, input);
            }
            if (existing == null) {
                replaceHelpers(school, input);
            }
            results.add(new SchoolResult(
                    school.getPublicCode(),
                    school.getName(),
                    action,
                    input.aliases(),
                    input.emailDomains(),
                    input.externalIdentifiers()
            ));
        }
        return new ImportResult(dryRun, results);
    }

    private void replaceHelpers(School school, PreparedSchool input) {
        aliasRepository.deleteAllBySchool(school);
        emailDomainRepository.deleteAllBySchool(school);
        externalIdentifierRepository.deleteAllBySchool(school);
        aliasRepository.flush();
        emailDomainRepository.flush();
        externalIdentifierRepository.flush();

        aliasRepository.saveAll(input.aliases().stream()
                .map(alias -> SchoolAlias.builder()
                        .school(school)
                        .alias(alias)
                        .normalizedAlias(normalizeSearch(alias))
                        .aliasType(SchoolAliasType.SEARCH)
                        .build())
                .toList());
        emailDomainRepository.saveAll(input.emailDomains().stream()
                .map(domain -> SchoolEmailDomain.builder()
                        .school(school)
                        .domain(domain)
                        .verificationEnabled(true)
                        .build())
                .toList());
        externalIdentifierRepository.saveAll(input.externalIdentifiers().entrySet().stream()
                .map(entry -> SchoolExternalIdentifier.builder()
                        .school(school)
                        .authority(entry.getKey())
                        .externalId(entry.getValue())
                        .build())
                .toList());
    }

    private List<PreparedSchool> prepare(List<SchoolInput> inputs) {
        Set<String> names = new HashSet<>();
        Set<String> codes = new HashSet<>();
        Set<String> domains = new HashSet<>();
        Set<String> externalIds = new HashSet<>();
        List<PreparedSchool> prepared = new ArrayList<>();

        for (SchoolInput input : inputs) {
            String name = limited(input.name(), "School name", 100);
            String normalizedName = normalizeSearch(name);
            if (!names.add(normalizedName)) {
                throw new IllegalArgumentException("Duplicate school name in import: " + name);
            }
            String schoolCode = blankToNull(input.schoolCode());
            if (schoolCode != null) {
                schoolCode = schoolCode.toUpperCase(Locale.ROOT);
                if (!PUBLIC_CODE.matcher(schoolCode).matches()) {
                    throw new IllegalArgumentException("Invalid school code: " + schoolCode);
                }
                if (!codes.add(schoolCode)) {
                    throw new IllegalArgumentException("Duplicate school code in import: " + schoolCode);
                }
            }

            List<String> preparedAliases = input.aliases() == null ? List.of() : input.aliases().stream()
                    .map(alias -> limited(alias, "School alias", 150))
                    .toList();
            Set<String> aliases = new HashSet<>();
            for (String alias : preparedAliases) {
                String normalized = normalizeSearch(alias);
                if (!aliases.add(normalized)) {
                    throw new IllegalArgumentException("Duplicate alias for school " + name + ": " + alias);
                }
            }

            List<String> preparedDomains = input.emailDomains() == null ? List.of() : input.emailDomains().stream()
                    .map(this::normalizeDomain)
                    .distinct()
                    .toList();
            for (String domain : preparedDomains) {
                if (!domains.add(domain)) {
                    throw new IllegalArgumentException("Duplicate school email domain in import: " + domain);
                }
            }

            Map<String, String> preparedExternalIds = new LinkedHashMap<>();
            if (input.externalIdentifiers() != null) {
                input.externalIdentifiers().forEach((authority, externalId) -> {
                    String normalizedAuthority = limited(authority, "External identifier authority", 50)
                            .toUpperCase(Locale.ROOT);
                    String normalizedExternalId = limited(externalId, "External identifier", 100);
                    String key = normalizedAuthority + ":" + normalizedExternalId;
                    if (!externalIds.add(key)) {
                        throw new IllegalArgumentException("Duplicate external identifier in import: " + key);
                    }
                    preparedExternalIds.put(normalizedAuthority, normalizedExternalId);
                });
            }
            prepared.add(new PreparedSchool(
                    schoolCode,
                    name,
                    input.active() == null || input.active(),
                    preparedAliases,
                    preparedDomains,
                    preparedExternalIds
            ));
        }
        return prepared;
    }

    private School resolveExisting(PreparedSchool input) {
        School byCode = input.schoolCode() == null
                ? null
                : schoolRepository.findByPublicCode(input.schoolCode()).orElse(null);
        if (input.schoolCode() != null && byCode == null) {
            throw new IllegalArgumentException("School code does not exist: " + input.schoolCode());
        }
        School byName = schoolRepository.findByNameIgnoreCase(input.name()).orElse(null);
        if (byCode != null && byName != null && !byCode.getId().equals(byName.getId())) {
            throw new IllegalStateException("School code and name resolve to different schools: " + input.name());
        }
        return byCode != null ? byCode : byName;
    }

    private boolean hasChanges(School school, PreparedSchool input) {
        if (!school.getName().equals(input.name()) || school.isActive() != input.active()) {
            return true;
        }
        Set<String> aliases = aliasRepository.findAllBySchoolOrderByAliasAsc(school).stream()
                .map(SchoolAlias::getAlias)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> domains = emailDomainRepository.findAllBySchoolOrderByDomainAsc(school).stream()
                .map(SchoolEmailDomain::getDomain)
                .collect(java.util.stream.Collectors.toSet());
        Map<String, String> identifiers = externalIdentifierRepository
                .findAllBySchoolOrderByAuthorityAscExternalIdAsc(school)
                .stream()
                .collect(java.util.stream.Collectors.toMap(
                        SchoolExternalIdentifier::getAuthority,
                        SchoolExternalIdentifier::getExternalId
                ));
        return !aliases.equals(Set.copyOf(input.aliases()))
                || !domains.equals(Set.copyOf(input.emailDomains()))
                || !identifiers.equals(input.externalIdentifiers());
    }

    private String normalizeDomain(String value) {
        String domain = required(value, "School email domain")
                .toLowerCase(Locale.ROOT)
                .replaceFirst("^@", "")
                .replaceFirst("\\.$", "");
        try {
            domain = IDN.toASCII(domain);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid school email domain: " + value);
        }
        if (!DOMAIN.matcher(domain).matches()) {
            throw new IllegalArgumentException("Invalid school email domain: " + value);
        }
        return domain;
    }

    public static String normalizeSearch(String value) {
        return Normalizer.normalize(required(value, "Search value"), Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{P}\\p{Z}\\s]+", "");
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }

    private static String limited(String value, String field, int maxLength) {
        String prepared = required(value, field);
        if (prepared.length() > maxLength) {
            throw new IllegalArgumentException(field + " must be at most " + maxLength + " characters");
        }
        return prepared;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private void requireAccess(Long accountId) {
        if (!importEnabled || !developerAccess.isDeveloper(accountId)) {
            throw new ForbiddenException("School import is disabled or requires developer access");
        }
    }

    public record SchoolInput(
            String schoolCode,
            String name,
            Boolean active,
            List<String> aliases,
            List<String> emailDomains,
            Map<String, String> externalIdentifiers
    ) { }

    private record PreparedSchool(
            String schoolCode,
            String name,
            boolean active,
            List<String> aliases,
            List<String> emailDomains,
            Map<String, String> externalIdentifiers
    ) { }

    public record SchoolResult(
            String schoolCode,
            String name,
            String action,
            List<String> aliases,
            List<String> emailDomains,
            Map<String, String> externalIdentifiers
    ) { }

    public record ImportResult(boolean dryRun, List<SchoolResult> schools) {
        public int submitted() {
            return schools.size();
        }
    }
}
