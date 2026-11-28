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
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.test.util.ReflectionTestUtils
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class SchoolImportServiceTest {

    @Mock lateinit var schools: SchoolRepository
    @Mock lateinit var aliases: SchoolAliasRepository
    @Mock lateinit var domains: SchoolEmailDomainRepository
    @Mock lateinit var externalIdentifiers: SchoolExternalIdentifierRepository
    @Mock lateinit var developerAccess: SchoolManagementDeveloperAccess

    private lateinit var service: SchoolImportService

    @BeforeEach
    fun setUp() {
        service = SchoolImportService(schools, aliases, domains, externalIdentifiers, developerAccess)
        ReflectionTestUtils.setField(service, "importEnabled", true)
    }

    @Test
    fun dryRunNormalizesOperatorInputWithoutWriting() {
        `when`(developerAccess.isDeveloper(7L)).thenReturn(true)
        `when`(schools.findByNameIgnoreCase("KAIST")).thenReturn(Optional.empty())

        val result = service.importSchools(
            7L,
            listOf(
                SchoolImportService.SchoolInput(
                    null,
                    "KAIST",
                    null,
                    listOf("Korea Advanced Institute of Science & Technology"),
                    listOf("@KAIST.AC.KR."),
                    mapOf("operator" to "kaist")
                )
            ),
            true
        )

        assertThat(result.dryRun).isTrue()
        val school = result.schools.single()
        assertThat(school.action).isEqualTo("CREATE")
        assertThat(school.schoolCode).isNull()
        assertThat(school.emailDomains).containsExactly("kaist.ac.kr")
        assertThat(school.externalIdentifiers).containsEntry("OPERATOR", "kaist")
        verifyNoInteractions(aliases, domains, externalIdentifiers)
    }

    @Test
    fun dryRunAcceptsTheSameDomainForSeparateSchools() {
        `when`(developerAccess.isDeveloper(7L)).thenReturn(true)
        `when`(schools.findByNameIgnoreCase("Seoul Campus")).thenReturn(Optional.empty())
        `when`(schools.findByNameIgnoreCase("Global Campus")).thenReturn(Optional.empty())

        val result = service.importSchools(
            7L,
            listOf(
                SchoolImportService.SchoolInput(name = "Seoul Campus", emailDomains = listOf("hufs.ac.kr")),
                SchoolImportService.SchoolInput(name = "Global Campus", emailDomains = listOf("@HUFS.AC.KR."))
            ),
            true
        )

        assertThat(result.schools.map { it.emailDomains })
            .containsExactly(listOf("hufs.ac.kr"), listOf("hufs.ac.kr"))
        verifyNoInteractions(domains)
    }

    @Test
    fun suppliedCodeCanOnlyAddressAnExistingSchool() {
        `when`(developerAccess.isDeveloper(7L)).thenReturn(true)
        `when`(schools.findByPublicCode("SC-1234ABCD")).thenReturn(Optional.empty())

        assertThatThrownBy {
            service.importSchools(
                7L,
                listOf(
                    SchoolImportService.SchoolInput(
                        "SC-1234ABCD", "KAIST", true, listOf(), listOf(), mapOf()
                    )
                ),
                true
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("does not exist")
    }

    @Test
    fun developerCanListTheCompleteEditableSchoolCatalog() {
        val school = School(id = 3L, name = "KAIST", active = true)
        ReflectionTestUtils.setField(school, "publicCode", "SC-1234ABCD")
        `when`(developerAccess.isDeveloper(7L)).thenReturn(true)
        `when`(schools.findAll()).thenReturn(listOf(school))
        `when`(aliases.findAllBySchoolOrderByAliasAsc(school)).thenReturn(
            listOf(
                SchoolAlias(
                    school = school,
                    alias = "한국과학기술원",
                    normalizedAlias = "한국과학기술원",
                    aliasType = SchoolAliasType.SEARCH
                )
            )
        )
        `when`(domains.findAllBySchoolOrderByDomainAsc(school)).thenReturn(
            listOf(SchoolEmailDomain(school = school, domain = "kaist.ac.kr"))
        )
        `when`(externalIdentifiers.findAllBySchoolOrderByAuthorityAscExternalIdAsc(school)).thenReturn(
            listOf(SchoolExternalIdentifier(school = school, authority = "KUSBF", externalId = "kaist"))
        )

        val catalog = service.listSchools(7L)

        assertThat(catalog).containsExactly(
            SchoolImportService.SchoolCatalogItem(
                schoolCode = "SC-1234ABCD",
                name = "KAIST",
                active = true,
                aliases = listOf("한국과학기술원"),
                emailDomains = listOf("kaist.ac.kr"),
                externalIdentifiers = mapOf("KUSBF" to "kaist")
            )
        )
    }

    @Test
    fun nonDeveloperCannotListSchoolCatalog() {
        `when`(developerAccess.isDeveloper(8L)).thenReturn(false)

        assertThatThrownBy { service.listSchools(8L) }
            .isInstanceOf(ForbiddenException::class.java)
        verifyNoInteractions(schools, aliases, domains, externalIdentifiers)
    }

    @Test
    fun importMustBeExplicitlyEnabledAndDeveloperAuthorized() {
        ReflectionTestUtils.setField(service, "importEnabled", false)

        assertThatThrownBy {
            service.importSchools(
                7L,
                listOf(
                    SchoolImportService.SchoolInput(null, "KAIST", true, listOf(), listOf(), mapOf())
                ),
                true
            )
        }.isInstanceOf(ForbiddenException::class.java)
        verifyNoInteractions(schools, aliases, domains, externalIdentifiers)
    }
}
