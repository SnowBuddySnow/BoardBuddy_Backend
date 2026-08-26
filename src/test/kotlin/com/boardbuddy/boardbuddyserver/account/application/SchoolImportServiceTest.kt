package com.boardbuddy.boardbuddyserver.account.application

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
