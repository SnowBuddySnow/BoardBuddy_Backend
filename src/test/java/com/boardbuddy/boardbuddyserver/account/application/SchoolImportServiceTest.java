package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolExternalIdentifierRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SchoolImportServiceTest {

    @Mock SchoolRepository schools;
    @Mock SchoolAliasRepository aliases;
    @Mock SchoolEmailDomainRepository domains;
    @Mock SchoolExternalIdentifierRepository externalIdentifiers;
    @Mock SchoolManagementDeveloperAccess developerAccess;

    private SchoolImportService service;

    @BeforeEach
    void setUp() {
        service = new SchoolImportService(schools, aliases, domains, externalIdentifiers, developerAccess);
        ReflectionTestUtils.setField(service, "importEnabled", true);
    }

    @Test
    void dryRunNormalizesOperatorInputWithoutWriting() {
        when(developerAccess.isDeveloper(7L)).thenReturn(true);
        when(schools.findByNameIgnoreCase("KAIST")).thenReturn(Optional.empty());

        SchoolImportService.ImportResult result = service.importSchools(7L, List.of(
                new SchoolImportService.SchoolInput(
                        null,
                        "KAIST",
                        null,
                        List.of("Korea Advanced Institute of Science & Technology"),
                        List.of("@KAIST.AC.KR."),
                        Map.of("operator", "kaist")
                )
        ), true);

        assertThat(result.dryRun()).isTrue();
        assertThat(result.schools()).singleElement().satisfies(school -> {
            assertThat(school.action()).isEqualTo("CREATE");
            assertThat(school.schoolCode()).isNull();
            assertThat(school.emailDomains()).containsExactly("kaist.ac.kr");
            assertThat(school.externalIdentifiers()).containsEntry("OPERATOR", "kaist");
        });
        verifyNoInteractions(aliases, domains, externalIdentifiers);
    }

    @Test
    void suppliedCodeCanOnlyAddressAnExistingSchool() {
        when(developerAccess.isDeveloper(7L)).thenReturn(true);
        when(schools.findByPublicCode("SC-1234ABCD")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.importSchools(7L, List.of(
                new SchoolImportService.SchoolInput(
                        "SC-1234ABCD", "KAIST", true, List.of(), List.of(), Map.of()
                )
        ), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    void importMustBeExplicitlyEnabledAndDeveloperAuthorized() {
        ReflectionTestUtils.setField(service, "importEnabled", false);

        assertThatThrownBy(() -> service.importSchools(7L, List.of(
                new SchoolImportService.SchoolInput(null, "KAIST", true, List.of(), List.of(), Map.of())
        ), true))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(schools, aliases, domains, externalIdentifiers);
    }
}
