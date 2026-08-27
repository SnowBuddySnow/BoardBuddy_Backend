package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAliasType
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain
import com.boardbuddy.boardbuddyserver.account.domain.SchoolExternalIdentifier
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolExternalIdentifierRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.IDN
import java.text.Normalizer
import java.util.Locale
import java.util.regex.Pattern

@Service
class SchoolImportService(
    private val schoolRepository: SchoolRepository,
    private val aliasRepository: SchoolAliasRepository,
    private val emailDomainRepository: SchoolEmailDomainRepository,
    private val externalIdentifierRepository: SchoolExternalIdentifierRepository,
    private val developerAccess: SchoolManagementDeveloperAccess
) {

    @Value("\${boardbuddy.school-management.import-enabled:false}")
    private var importEnabled: Boolean = false

    @Transactional(readOnly = true)
    fun listSchools(accountId: Long): List<SchoolCatalogItem> {
        requireAccess(accountId)
        return schoolRepository.findAll()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .map { school ->
                SchoolCatalogItem(
                    schoolCode = school.publicCode ?: "",
                    name = school.name,
                    active = school.active,
                    aliases = aliasRepository.findAllBySchoolOrderByAliasAsc(school).map { it.alias },
                    emailDomains = emailDomainRepository.findAllBySchoolOrderByDomainAsc(school).map { it.domain },
                    externalIdentifiers = externalIdentifierRepository
                        .findAllBySchoolOrderByAuthorityAscExternalIdAsc(school)
                        .associate { it.authority to it.externalId }
                )
            }
    }

    @Transactional
    fun importSchools(accountId: Long, inputs: List<SchoolInput>?, dryRun: Boolean): ImportResult {
        requireAccess(accountId)
        if (inputs.isNullOrEmpty()) {
            throw IllegalArgumentException("At least one school is required")
        }
        if (inputs.size > 500) {
            throw IllegalArgumentException("A school import is limited to 500 schools")
        }

        val prepared = prepare(inputs)
        val results = mutableListOf<SchoolResult>()
        for (input in prepared) {
            val existing = resolveExisting(input)
            val action = if (existing == null) {
                "CREATE"
            } else if (hasChanges(existing, input)) {
                "UPDATE"
            } else {
                "UNCHANGED"
            }
            if (dryRun) {
                results.add(
                    SchoolResult(
                        existing?.publicCode,
                        input.name,
                        action,
                        input.aliases,
                        input.emailDomains,
                        input.externalIdentifiers
                    )
                )
                continue
            }

            var school = existing
            if (school == null) {
                school = schoolRepository.saveAndFlush(
                    School(
                        name = input.name,
                        active = input.active
                    )
                )
            } else {
                school.update(input.name, input.active)
                schoolRepository.saveAndFlush(school)
                replaceHelpers(school, input)
            }
            if (existing == null) {
                replaceHelpers(school, input)
            }
            results.add(
                SchoolResult(
                    school.publicCode,
                    school.name,
                    action,
                    input.aliases,
                    input.emailDomains,
                    input.externalIdentifiers
                )
            )
        }
        return ImportResult(dryRun, results)
    }

    private fun replaceHelpers(school: School, input: PreparedSchool) {
        aliasRepository.deleteAllBySchool(school)
        emailDomainRepository.deleteAllBySchool(school)
        externalIdentifierRepository.deleteAllBySchool(school)
        aliasRepository.flush()
        emailDomainRepository.flush()
        externalIdentifierRepository.flush()

        aliasRepository.saveAll(
            input.aliases.map { alias ->
                SchoolAlias(
                    school = school,
                    alias = alias,
                    normalizedAlias = normalizeSearch(alias),
                    aliasType = SchoolAliasType.SEARCH
                )
            }
        )
        emailDomainRepository.saveAll(
            input.emailDomains.map { domain ->
                SchoolEmailDomain(
                    school = school,
                    domain = domain,
                    verificationEnabled = true
                )
            }
        )
        externalIdentifierRepository.saveAll(
            input.externalIdentifiers.entries.map { entry ->
                SchoolExternalIdentifier(
                    school = school,
                    authority = entry.key,
                    externalId = entry.value
                )
            }
        )
    }

    private fun prepare(inputs: List<SchoolInput>): List<PreparedSchool> {
        val names = mutableSetOf<String>()
        val codes = mutableSetOf<String>()
        val domains = mutableSetOf<String>()
        val externalIds = mutableSetOf<String>()
        val prepared = mutableListOf<PreparedSchool>()

        for (input in inputs) {
            val name = limited(input.name, "School name", 100)
            val normalizedName = normalizeSearch(name)
            if (!names.add(normalizedName)) {
                throw IllegalArgumentException("Duplicate school name in import: $name")
            }
            var schoolCode = blankToNull(input.schoolCode)
            if (schoolCode != null) {
                schoolCode = schoolCode.uppercase(Locale.ROOT)
                if (!PUBLIC_CODE.matcher(schoolCode).matches()) {
                    throw IllegalArgumentException("Invalid school code: $schoolCode")
                }
                if (!codes.add(schoolCode)) {
                    throw IllegalArgumentException("Duplicate school code in import: $schoolCode")
                }
            }

            val preparedAliases = input.aliases?.map { alias -> limited(alias, "School alias", 150) } ?: listOf()
            val aliases = mutableSetOf<String>()
            for (alias in preparedAliases) {
                val normalized = normalizeSearch(alias)
                if (!aliases.add(normalized)) {
                    throw IllegalArgumentException("Duplicate alias for school $name: $alias")
                }
            }

            val preparedDomains = input.emailDomains?.map { normalizeDomain(it) }?.distinct() ?: listOf()
            for (domain in preparedDomains) {
                if (!domains.add(domain)) {
                    throw IllegalArgumentException("Duplicate school email domain in import: $domain")
                }
            }

            val preparedExternalIds = LinkedHashMap<String, String>()
            input.externalIdentifiers?.forEach { (authority, externalId) ->
                val normalizedAuthority = limited(authority, "External identifier authority", 50)
                    .uppercase(Locale.ROOT)
                val normalizedExternalId = limited(externalId, "External identifier", 100)
                val key = "$normalizedAuthority:$normalizedExternalId"
                if (!externalIds.add(key)) {
                    throw IllegalArgumentException("Duplicate external identifier in import: $key")
                }
                preparedExternalIds[normalizedAuthority] = normalizedExternalId
            }
            prepared.add(
                PreparedSchool(
                    schoolCode,
                    name,
                    input.active ?: true,
                    preparedAliases,
                    preparedDomains,
                    preparedExternalIds
                )
            )
        }
        return prepared
    }

    private fun resolveExisting(input: PreparedSchool): School? {
        val byCode = if (input.schoolCode == null) {
            null
        } else {
            schoolRepository.findByPublicCode(input.schoolCode).orElse(null)
        }
        if (input.schoolCode != null && byCode == null) {
            throw IllegalArgumentException("School code does not exist: ${input.schoolCode}")
        }
        val byName = schoolRepository.findByNameIgnoreCase(input.name).orElse(null)
        if (byCode != null && byName != null && byCode.id != byName.id) {
            throw IllegalStateException("School code and name resolve to different schools: ${input.name}")
        }
        return byCode ?: byName
    }

    private fun hasChanges(school: School, input: PreparedSchool): Boolean {
        if (school.name != input.name || school.active != input.active) {
            return true
        }
        val aliases = aliasRepository.findAllBySchoolOrderByAliasAsc(school).map { it.alias }.toSet()
        val domains = emailDomainRepository.findAllBySchoolOrderByDomainAsc(school).map { it.domain }.toSet()
        val identifiers = externalIdentifierRepository
            .findAllBySchoolOrderByAuthorityAscExternalIdAsc(school)
            .associate { it.authority to it.externalId }
        return aliases != input.aliases.toSet() ||
            domains != input.emailDomains.toSet() ||
            identifiers != input.externalIdentifiers
    }

    private fun normalizeDomain(value: String): String {
        var domain = required(value, "School email domain")
            .lowercase(Locale.ROOT)
            .replaceFirst(Regex("^@"), "")
            .replaceFirst(Regex("\\.$"), "")
        domain = try {
            IDN.toASCII(domain)
        } catch (ex: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid school email domain: $value")
        }
        if (!DOMAIN.matcher(domain).matches()) {
            throw IllegalArgumentException("Invalid school email domain: $value")
        }
        return domain
    }

    private fun blankToNull(value: String?): String? {
        return if (value.isNullOrBlank()) null else value.trim()
    }

    private fun requireAccess(accountId: Long) {
        if (!importEnabled || !developerAccess.isDeveloper(accountId)) {
            throw ForbiddenException("School import is disabled or requires developer access")
        }
    }

    data class SchoolInput(
        val schoolCode: String? = null,
        val name: String,
        val active: Boolean? = null,
        val aliases: List<String>? = null,
        val emailDomains: List<String>? = null,
        val externalIdentifiers: Map<String, String>? = null
    )

    private data class PreparedSchool(
        val schoolCode: String?,
        val name: String,
        val active: Boolean,
        val aliases: List<String>,
        val emailDomains: List<String>,
        val externalIdentifiers: Map<String, String>
    )

    data class SchoolResult(
        val schoolCode: String?,
        val name: String,
        val action: String,
        val aliases: List<String>,
        val emailDomains: List<String>,
        val externalIdentifiers: Map<String, String>
    )

    data class SchoolCatalogItem(
        val schoolCode: String,
        val name: String,
        val active: Boolean,
        val aliases: List<String>,
        val emailDomains: List<String>,
        val externalIdentifiers: Map<String, String>
    )

    data class ImportResult(val dryRun: Boolean, val schools: List<SchoolResult>) {
        fun submitted(): Int {
            return schools.size
        }
    }

    companion object {
        private val PUBLIC_CODE = Pattern.compile("SC-[0-9A-HJKMNP-TV-Z]{8}")
        private val DOMAIN = Pattern.compile(
            "^(?=.{1,253}\$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}\$"
        )

        @JvmStatic
        fun normalizeSearch(value: String): String {
            return Normalizer.normalize(required(value, "Search value"), Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT)
                .replace(Regex("[\\p{P}\\p{Z}\\s]+"), "")
        }

        private fun required(value: String?, field: String): String {
            if (value.isNullOrBlank()) {
                throw IllegalArgumentException("$field is required")
            }
            return value.trim()
        }

        private fun limited(value: String?, field: String, maxLength: Int): String {
            val prepared = required(value, field)
            if (prepared.length > maxLength) {
                throw IllegalArgumentException("$field must be at most $maxLength characters")
            }
            return prepared
        }
    }
}
