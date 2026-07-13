package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrewAdminServiceTest {

    @Mock AccountRepository accountRepository;
    @Mock SchoolRepository schoolRepository;
    @Mock CoreCrewRepository crewRepository;
    @Mock SchoolManagementDeveloperAccess schoolManagementDeveloperAccess;
    @InjectMocks CrewAdminService service;

    @Test
    void platformAdminCreatesCrewWithHashedPin() {
        Account admin = Account.builder().id(1L).isPlatformAdmin(true).build();
        School school = School.builder().id(3L).name("Test University").build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(admin));
        when(schoolRepository.findById(3L)).thenReturn(Optional.of(school));
        when(crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, "Test Crew")).thenReturn(false);
        when(crewRepository.save(org.mockito.ArgumentMatchers.any(CoreCrew.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.create(1L, command("Test Crew", 3L, "1234"));

        ArgumentCaptor<CoreCrew> captor = ArgumentCaptor.forClass(CoreCrew.class);
        verify(crewRepository).save(captor.capture());
        CoreCrew saved = captor.getValue();
        assertThat(saved.getName()).isEqualTo("Test Crew");
        assertThat(saved.getAffiliatedSchool()).isSameAs(school);
        assertThat(saved.getCrewPinHash()).isNotEqualTo("1234");
        assertThat(new BCryptPasswordEncoder().matches("1234", saved.getCrewPinHash())).isTrue();
    }

    @Test
    void nonAdminCannotCreateCrew() {
        when(accountRepository.findById(2L)).thenReturn(Optional.of(Account.builder().id(2L).build()));

        assertThatThrownBy(() -> service.create(2L, command("Test Crew", 3L, "1234")))
                .isInstanceOf(ForbiddenException.class);
        verify(schoolRepository, never()).findById(3L);
        verify(crewRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void duplicateSchoolAndCrewNameIsRejected() {
        Account admin = Account.builder().id(1L).isPlatformAdmin(true).build();
        School school = School.builder().id(3L).name("Test University").build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(admin));
        when(schoolRepository.findById(3L)).thenReturn(Optional.of(school));
        when(crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, "Test Crew")).thenReturn(true);

        assertThatThrownBy(() -> service.create(1L, command("Test Crew", 3L, "1234")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already exists");
        verify(crewRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void crewWithoutSchoolIsNotKusbfAssociated() {
        Account admin = Account.builder().id(1L).isPlatformAdmin(true).build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(admin));
        when(crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCase("Independent Crew")).thenReturn(false);
        when(crewRepository.save(org.mockito.ArgumentMatchers.any(CoreCrew.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CoreCrew crew = service.create(1L, command("Independent Crew", null, "1234"));

        assertThat(crew.getAffiliatedSchool()).isNull();
        assertThat(crew.isKusbfAssociated()).isFalse();
        verify(schoolRepository, never()).findById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void platformAdminCanCreateSchool() {
        when(schoolManagementDeveloperAccess.isDeveloper(1L)).thenReturn(true);
        when(schoolRepository.existsByNameIgnoreCase("New University")).thenReturn(false);
        when(schoolRepository.save(org.mockito.ArgumentMatchers.any(School.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        School school = service.createSchool(1L, new CrewAdminService.CreateSchoolCommand("  New University  "));

        assertThat(school.getName()).isEqualTo("New University");
    }

    @Test
    void duplicateSchoolNameIsRejected() {
        when(schoolManagementDeveloperAccess.isDeveloper(1L)).thenReturn(true);
        when(schoolRepository.existsByNameIgnoreCase("New University")).thenReturn(true);

        assertThatThrownBy(() -> service.createSchool(1L, new CrewAdminService.CreateSchoolCommand("New University")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already exists");
        verify(schoolRepository, never()).save(org.mockito.ArgumentMatchers.any(School.class));
    }

    @Test
    void platformAdminWhoIsNotDeveloperCannotCreateSchool() {
        when(schoolManagementDeveloperAccess.isDeveloper(1L)).thenReturn(false);

        assertThatThrownBy(() -> service.createSchool(1L, new CrewAdminService.CreateSchoolCommand("New University")))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Developer account");
        verify(schoolRepository, never()).existsByNameIgnoreCase(org.mockito.ArgumentMatchers.anyString());
    }

    private CrewAdminService.CreateCrewCommand command(String name, Long schoolId, String pin) {
        return new CrewAdminService.CreateCrewCommand(
                name, schoolId, pin, 8, true, 7,
                DayOfWeek.FRIDAY, LocalTime.of(18, 0), 3, null
        );
    }
}
