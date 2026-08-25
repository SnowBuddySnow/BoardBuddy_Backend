package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrewAdminServiceTest {

    @Mock AccountRepository accountRepository;
    @Mock AccountProfileRepository profileRepository;
    @Mock SchoolRepository schoolRepository;
    @Mock CoreCrewRepository crewRepository;
    @Mock CrewMembershipRepository membershipRepository;
    @Mock SchoolManagementDeveloperAccess schoolManagementDeveloperAccess;
    @InjectMocks CrewAdminService service;

    @Test
    void activeUserCreatesPendingCrewRequestWithRandomHashedPin() {
        Account requester = activeAccount(1L);
        prepareRequester(requester);
        when(crewRepository.save(org.mockito.ArgumentMatchers.any(CoreCrew.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.create(1L, command("Test Crew"));

        ArgumentCaptor<CoreCrew> captor = ArgumentCaptor.forClass(CoreCrew.class);
        verify(crewRepository).save(captor.capture());
        CoreCrew saved = captor.getValue();
        assertThat(saved.getName()).isEqualTo("Test Crew");
        assertThat(saved.getAffiliatedSchool()).isNull();
        assertThat(saved.getStatus()).isEqualTo(CrewStatus.INACTIVE);
        assertThat(saved.getApprovalStatus()).isEqualTo(CrewApprovalStatus.PENDING);
        assertThat(saved.getRequestedBy()).isSameAs(requester);
        assertThat(saved.isSeasonHouseActive()).isFalse();
        assertThat(saved.getCrewPin()).matches("\\d{4}");
        assertThat(saved.getCrewPinHash()).isNotEqualTo(saved.getCrewPin());
        assertThat(new BCryptPasswordEncoder().matches(saved.getCrewPin(), saved.getCrewPinHash())).isTrue();
        assertThat(saved.getReservationOpenDay()).isNull();
        assertThat(saved.getReservationOpenTime()).isNull();
        assertThat(saved.getReservationOpenOffsetDays()).isNull();
    }

    @Test
    void inactiveAccountCannotRequestCrewCreation() {
        when(accountRepository.findById(2L)).thenReturn(Optional.of(Account.builder().id(2L).build()));

        assertThatThrownBy(() -> service.create(2L, command("Test Crew")))
                .isInstanceOf(ForbiddenException.class);
        verify(crewRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void requesterCannotCreateSecondPendingCrewRequest() {
        Account requester = activeAccount(1L);
        when(accountRepository.findById(1L)).thenReturn(Optional.of(requester));
        when(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(crewRepository.existsByRequestedByAndApprovalStatus(requester, CrewApprovalStatus.PENDING))
                .thenReturn(true);

        assertThatThrownBy(() -> service.create(1L, command("Second Crew")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pending");
        verify(crewRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void duplicateUnlinkedCrewNameIsRejected() {
        Account requester = activeAccount(1L);
        prepareRequester(requester);
        when(crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
                "Test Crew",
                CrewApprovalStatus.REJECTED
        )).thenReturn(true);

        assertThatThrownBy(() -> service.create(1L, command("Test Crew")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already exists");
        verify(crewRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void creationRequestDoesNotLinkSchoolBeforeSeparateAffiliationApproval() {
        Account requester = activeAccount(1L);
        prepareRequester(requester);
        when(crewRepository.save(org.mockito.ArgumentMatchers.any(CoreCrew.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CoreCrew crew = service.create(1L, command("Independent Crew"));

        assertThat(crew.getAffiliatedSchool()).isNull();
        assertThat(crew.isKusbfAssociated()).isFalse();
        verify(schoolRepository, never()).findById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void developerApprovesCrewAndRequesterBecomesCaptain() {
        Account developer = activeAccount(99L);
        Account requester = activeAccount(1L);
        CoreCrew crew = pendingCrew(requester);
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true);
        when(crewRepository.findById(10L)).thenReturn(Optional.of(crew));
        when(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
                .thenReturn(Optional.empty());

        CoreCrew reviewed = service.review(99L, 10L,
                new CrewAdminService.ReviewCrewCommand(CrewAdminService.CrewApprovalDecision.APPROVE, " approved "));

        assertThat(reviewed.getApprovalStatus()).isEqualTo(CrewApprovalStatus.APPROVED);
        assertThat(reviewed.getStatus()).isEqualTo(CrewStatus.ACTIVE);
        assertThat(reviewed.getReviewedBy()).isSameAs(developer);
        assertThat(reviewed.getApprovalNote()).isEqualTo("approved");
        ArgumentCaptor<CrewMembership> membershipCaptor = ArgumentCaptor.forClass(CrewMembership.class);
        verify(membershipRepository).save(membershipCaptor.capture());
        assertThat(membershipCaptor.getValue().getAccount()).isSameAs(requester);
        assertThat(membershipCaptor.getValue().getCrew()).isSameAs(crew);
        assertThat(membershipCaptor.getValue().getRole()).isEqualTo(CrewRole.CREW_CAPTAIN);
        assertThat(membershipCaptor.getValue().getStatus()).isEqualTo(CrewMembershipStatus.ACTIVE);
    }

    @Test
    void nonDeveloperCannotReviewCrew() {
        when(accountRepository.findById(2L)).thenReturn(Optional.of(activeAccount(2L)));
        when(schoolManagementDeveloperAccess.isDeveloper(2L)).thenReturn(false);

        assertThatThrownBy(() -> service.review(2L, 10L,
                new CrewAdminService.ReviewCrewCommand(CrewAdminService.CrewApprovalDecision.APPROVE, null)))
                .isInstanceOf(ForbiddenException.class);
        verify(crewRepository, never()).findById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void developerRejectsCrewWithoutCreatingMembership() {
        Account developer = activeAccount(99L);
        CoreCrew crew = pendingCrew(activeAccount(1L));
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true);
        when(crewRepository.findById(10L)).thenReturn(Optional.of(crew));

        CoreCrew reviewed = service.review(99L, 10L,
                new CrewAdminService.ReviewCrewCommand(CrewAdminService.CrewApprovalDecision.REJECT, "duplicate"));

        assertThat(reviewed.getApprovalStatus()).isEqualTo(CrewApprovalStatus.REJECTED);
        assertThat(reviewed.getStatus()).isEqualTo(CrewStatus.ARCHIVED);
        verify(membershipRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void developerAffiliatesApprovedCrewWithSchool() {
        Account developer = activeAccount(99L);
        School school = School.builder().id(7L).name("Test University").build();
        CoreCrew crew = approvedCrew();
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true);
        when(crewRepository.findById(10L)).thenReturn(Optional.of(crew));
        when(schoolRepository.findByIdAndActiveTrue(7L)).thenReturn(Optional.of(school));
        when(crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, crew.getName())).thenReturn(false);

        CoreCrew affiliated = service.affiliateSchool(99L, 10L, 7L);

        assertThat(affiliated.getAffiliatedSchool()).isSameAs(school);
        assertThat(affiliated.isKusbfAssociated()).isTrue();
    }

    @Test
    void pendingCrewCannotBeAffiliatedWithSchool() {
        Account developer = activeAccount(99L);
        School school = School.builder().id(7L).name("Test University").build();
        CoreCrew crew = pendingCrew(activeAccount(1L));
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true);
        when(crewRepository.findById(10L)).thenReturn(Optional.of(crew));
        when(schoolRepository.findByIdAndActiveTrue(7L)).thenReturn(Optional.of(school));
        when(crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, crew.getName())).thenReturn(false);

        assertThatThrownBy(() -> service.affiliateSchool(99L, 10L, 7L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("approved crews");
    }

    @Test
    void nonDeveloperCannotAffiliateCrewWithSchool() {
        when(accountRepository.findById(2L)).thenReturn(Optional.of(activeAccount(2L)));
        when(schoolManagementDeveloperAccess.isDeveloper(2L)).thenReturn(false);

        assertThatThrownBy(() -> service.affiliateSchool(2L, 10L, 7L))
                .isInstanceOf(ForbiddenException.class);
        verify(crewRepository, never()).findById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void developerAdminDataIncludesCapabilityAndAllCrews() {
        Account developer = activeAccount(99L);
        Account requester = activeAccount(1L);
        CoreCrew crew = approvedCrew(requester);
        School school = School.builder().id(7L).name("Test University").build();
        AccountProfile requesterProfile = AccountProfile.builder()
                .accountId(requester.getId())
                .account(requester)
                .displayName("김지원")
                .school(school)
                .build();
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true);
        when(crewRepository.findAll()).thenReturn(List.of(crew));
        when(schoolRepository.findAll()).thenReturn(List.of(school));
        when(profileRepository.findAllById(List.of(requester.getId()))).thenReturn(List.of(requesterProfile));

        CrewAdminService.AdminCrewData data = service.getAdminData(99L, false);

        assertThat(data.developerAccess()).isTrue();
        assertThat(data.crews()).containsExactly(crew);
        assertThat(data.schools()).containsExactly(school);
        assertThat(data.requesterDetails().get(requester.getId()))
                .isEqualTo(new CrewAdminService.RequesterDetails("김*원", 7L, "Test University"));
    }

    @Test
    void requesterNamesArePrivacyMaskedByUnicodeCharacter() {
        assertThat(CrewAdminService.maskName("김지원")).isEqualTo("김*원");
        assertThat(CrewAdminService.maskName("이수")).isEqualTo("이*");
        assertThat(CrewAdminService.maskName("Alex")).isEqualTo("A**x");
        assertThat(CrewAdminService.maskName("민")).isEqualTo("*");
    }

    private CrewAdminService.CreateCrewCommand command(String name) {
        return new CrewAdminService.CreateCrewCommand(name, null);
    }

    private void prepareRequester(Account requester) {
        when(accountRepository.findById(requester.getId())).thenReturn(Optional.of(requester));
        when(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(crewRepository.existsByRequestedByAndApprovalStatus(requester, CrewApprovalStatus.PENDING))
                .thenReturn(false);
        when(crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(CrewApprovalStatus.REJECTED)
        )).thenReturn(false);
    }

    private Account activeAccount(Long id) {
        return Account.builder().id(id).status(AccountStatus.ACTIVE).build();
    }

    private CoreCrew pendingCrew(Account requester) {
        return CoreCrew.builder()
                .id(10L)
                .name("Pending Crew")
                .status(CrewStatus.INACTIVE)
                .approvalStatus(CrewApprovalStatus.PENDING)
                .requestedBy(requester)
                .seasonHouseActive(false)
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPin("1234")
                .crewPinHash("hash")
                .build();
    }

    private CoreCrew approvedCrew(Account requester) {
        return CoreCrew.builder()
                .id(10L)
                .name("Approved Crew")
                .status(CrewStatus.ACTIVE)
                .approvalStatus(CrewApprovalStatus.APPROVED)
                .requestedBy(requester)
                .seasonHouseActive(false)
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPin("1234")
                .crewPinHash("hash")
                .build();
    }

    private CoreCrew approvedCrew() {
        return CoreCrew.builder()
                .id(10L)
                .name("Approved Crew")
                .status(CrewStatus.ACTIVE)
                .approvalStatus(CrewApprovalStatus.APPROVED)
                .seasonHouseActive(false)
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPin("1234")
                .crewPinHash("hash")
                .build();
    }
}
