package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrewSchoolVerificationPolicyTest {

    @Mock AccountRepository accountRepository;
    @Mock AccountProfileRepository profileRepository;
    @Mock CoreCrewRepository crewRepository;
    @Mock CrewMembershipRepository membershipRepository;
    @Mock MembershipApplicationRepository applicationRepository;
    @Mock ReservationBookingRepository bookingRepository;
    @Mock Clock clock;
    @InjectMocks CrewService service;

    @Test
    void unverifiedAccountCannotApplyWhenCrewRequiresSchoolVerification() {
        Account applicant = account(1L, UniversityVerificationStatus.NOT_VERIFIED);
        CoreCrew crew = crew(true);
        prepareCrewLookup(applicant, crew);

        assertThatThrownBy(() -> service.apply(applicant.getId(), crew.getId(), "1234"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("School verification is required");
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void verifiedAccountCanApplyWhenCrewRequiresSchoolVerification() {
        Account applicant = account(1L, UniversityVerificationStatus.VERIFIED);
        CoreCrew crew = crew(true);
        prepareCrewLookup(applicant, crew);
        when(membershipRepository.findByAccountAndStatus(applicant, CrewMembershipStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(applicationRepository.existsByAccountAndCrewAndStatus(
                applicant,
                crew,
                MembershipApplicationStatus.PENDING
        )).thenReturn(false);

        service.apply(applicant.getId(), crew.getId(), "1234");

        verify(applicationRepository).save(any(MembershipApplication.class));
    }

    @Test
    void pendingUnverifiedApplicationCannotBeApprovedAfterPolicyIsEnabled() {
        Account manager = account(9L, UniversityVerificationStatus.NOT_VERIFIED);
        Account applicant = account(1L, UniversityVerificationStatus.NOT_VERIFIED);
        CoreCrew crew = crew(true);
        CrewMembership managerMembership = managerMembership(manager, crew);
        MembershipApplication application = MembershipApplication.builder()
                .id(55L)
                .account(applicant)
                .crew(crew)
                .status(MembershipApplicationStatus.PENDING)
                .build();
        prepareManagerLookup(manager, crew, managerMembership);
        when(applicationRepository.findById(application.getId())).thenReturn(Optional.of(application));
        prepareClock();

        assertThatThrownBy(() -> service.processApplication(
                manager.getId(), crew.getId(), application.getId(), true
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("School verification is required");

        assertThat(application.getStatus()).isEqualTo(MembershipApplicationStatus.PENDING);
        verify(membershipRepository, never()).save(any());
    }

    @Test
    void enablingPolicyDoesNotRevokeExistingMemberships() {
        Account manager = account(9L, UniversityVerificationStatus.NOT_VERIFIED);
        CoreCrew crew = crew(false);
        CrewMembership existingMembership = managerMembership(manager, crew);
        prepareManagerLookup(manager, crew, existingMembership);

        service.update(manager.getId(), crew.getId(), new CrewService.UpdateCrewCommand(
                null, null, null, null, null, null, null, null, true
        ));

        assertThat(crew.isSchoolVerificationRequired()).isTrue();
        assertThat(existingMembership.getStatus()).isEqualTo(CrewMembershipStatus.ACTIVE);
    }

    private void prepareCrewLookup(Account account, CoreCrew crew) {
        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
        when(crewRepository.findById(crew.getId())).thenReturn(Optional.of(crew));
    }

    private void prepareManagerLookup(Account manager, CoreCrew crew, CrewMembership membership) {
        prepareCrewLookup(manager, crew);
        when(membershipRepository.findByAccountAndCrewAndStatus(
                manager,
                crew,
                CrewMembershipStatus.ACTIVE
        )).thenReturn(Optional.of(membership));
    }

    private void prepareClock() {
        when(clock.instant()).thenReturn(Instant.parse("2026-08-24T12:00:00Z"));
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    private Account account(Long id, UniversityVerificationStatus verificationStatus) {
        return Account.builder()
                .id(id)
                .universityVerificationStatus(verificationStatus)
                .build();
    }

    private CoreCrew crew(boolean schoolVerificationRequired) {
        return CoreCrew.builder()
                .id(11L)
                .name("Verification Crew")
                .status(CrewStatus.ACTIVE)
                .schoolVerificationRequired(schoolVerificationRequired)
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPin("1234")
                .crewPinHash(new BCryptPasswordEncoder().encode("1234"))
                .build();
    }

    private CrewMembership managerMembership(Account manager, CoreCrew crew) {
        return CrewMembership.builder()
                .id(20L)
                .account(manager)
                .crew(crew)
                .role(CrewRole.CREW_MANAGER)
                .managerAccess(true)
                .status(CrewMembershipStatus.ACTIVE)
                .build();
    }
}
