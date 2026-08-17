package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserAdminServiceTest {

    @Mock AccountRepository accountRepository;
    @Mock AccountProfileRepository profileRepository;
    @Mock CrewMembershipRepository membershipRepository;
    @Mock CrewEventManagerAssignmentRepository eventManagerAssignmentRepository;
    @Mock SchoolManagementDeveloperAccess developerAccess;
    @InjectMocks UserAdminService service;

    @Test
    void developerSearchReturnsDisplayNameAlongsideIdentifiers() {
        Account user = activeAccount(12L);
        AccountProfile profile = AccountProfile.builder()
                .accountId(12L)
                .account(user)
                .displayName("김보드")
                .gender(ProfileGender.MALE)
                .build();
        CoreCrew crew = CoreCrew.builder().id(5L).name("Searchable Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_MANAGER);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.searchForAdministration(org.mockito.ArgumentMatchers.eq("김보드"), any(Pageable.class)))
                .thenReturn(List.of(user));
        when(profileRepository.findByAccountIdIn(List.of(12L))).thenReturn(List.of(profile));
        when(membershipRepository.findAllByAccount_IdInAndStatus(
                List.of(12L), CrewMembershipStatus.ACTIVE
        )).thenReturn(List.of(membership));

        List<UserAdminService.UserAdminSummary> result = service.search(99L, " 김보드 ", 25);

        assertThat(result).singleElement().satisfies(summary -> {
            assertThat(summary.accountId()).isEqualTo(12L);
            assertThat(summary.name()).isEqualTo("김보드");
            assertThat(summary.accountStatus()).isEqualTo(AccountStatus.ACTIVE);
            assertThat(summary.crewMemberships()).singleElement()
                    .extracting(UserAdminService.CrewMembershipSummary::role)
                    .isEqualTo(CrewRole.CREW_MANAGER);
        });
    }

    @Test
    void numericSearchAlsoFindsExactInternalAccountId() {
        Account user = activeAccount(12L);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(accountRepository.searchForAdministration(org.mockito.ArgumentMatchers.eq("12"), any(Pageable.class)))
                .thenReturn(List.of());
        when(profileRepository.findByAccountIdIn(List.of(12L))).thenReturn(List.of());

        assertThat(service.search(99L, "12", 25))
                .extracting(UserAdminService.UserAdminSummary::accountId)
                .containsExactly(12L);
    }

    @Test
    void developerCanPromoteAndDemoteActivePlatformAdmin() {
        Account user = activeAccount(12L);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(profileRepository.findByAccount(user)).thenReturn(Optional.empty());

        UserAdminService.UserAdminSummary promoted = service.updatePlatformAdmin(99L, 12L, true);
        UserAdminService.UserAdminSummary demoted = service.updatePlatformAdmin(99L, 12L, false);

        assertThat(promoted.platformAdmin()).isTrue();
        assertThat(demoted.platformAdmin()).isFalse();
        assertThat(user.isPlatformAdmin()).isFalse();
    }

    @Test
    void nonDeveloperCannotSearchOrChangeUserAccess() {
        when(developerAccess.isDeveloper(2L)).thenReturn(false);

        assertThatThrownBy(() -> service.search(2L, "Kim", 25))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.updatePlatformAdmin(2L, 12L, true))
                .isInstanceOf(ForbiddenException.class);
        verify(accountRepository, never()).searchForAdministration(any(), any());
        verify(accountRepository, never()).findById(any());
    }

    @Test
    void inactiveAccountCannotBePromoted() {
        Account user = Account.builder().id(12L).status(AccountStatus.SUSPENDED).build();
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.updatePlatformAdmin(99L, 12L, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("active accounts");
        assertThat(user.isPlatformAdmin()).isFalse();
    }

    @Test
    void developerCanChangeMemberAndManagerRoles() {
        Account user = activeAccount(12L);
        CoreCrew crew = CoreCrew.builder().id(5L).name("Flexible Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_MEMBER);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));
        when(profileRepository.findByAccount(user)).thenReturn(Optional.empty());

        UserAdminService.UserAdminSummary updated = service.updateCrewRole(
                99L, 12L, 5L, CrewRole.CREW_MANAGER
        );

        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_MANAGER);
        assertThat(updated.crewMemberships()).singleElement()
                .extracting(UserAdminService.CrewMembershipSummary::role)
                .isEqualTo(CrewRole.CREW_MANAGER);
    }

    @Test
    void assigningCaptainTransfersExistingCaptainToManager() {
        Account user = activeAccount(12L);
        Account currentCaptainAccount = activeAccount(13L);
        CoreCrew crew = CoreCrew.builder().id(5L).name("Flexible Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_MEMBER);
        CrewMembership currentCaptain = activeMembership(101L, currentCaptainAccount, crew, CrewRole.CREW_CAPTAIN);
        currentCaptain.setManagerAccess(true);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));
        when(membershipRepository.findAllByCrewAndStatusAndRole(
                crew, CrewMembershipStatus.ACTIVE, CrewRole.CREW_CAPTAIN
        )).thenReturn(List.of(currentCaptain));
        when(profileRepository.findByAccount(user)).thenReturn(Optional.empty());

        service.updateCrewRole(99L, 12L, 5L, CrewRole.CREW_CAPTAIN);

        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_CAPTAIN);
        assertThat(currentCaptain.getRole()).isEqualTo(CrewRole.CREW_MANAGER);
    }

    @Test
    void soleCrewCreatorCanBeAssignedCaptainWhenCrewHasNoCaptain() {
        Account creator = activeAccount(12L);
        CoreCrew crew = CoreCrew.builder()
                .id(5L)
                .name("Creator Crew")
                .requestedBy(creator)
                .build();
        CrewMembership membership = activeMembership(100L, creator, crew, CrewRole.CREW_MANAGER);
        membership.setManagerAccess(true);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(creator));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));
        when(membershipRepository.findAllByCrewAndStatusAndRole(
                crew, CrewMembershipStatus.ACTIVE, CrewRole.CREW_CAPTAIN
        )).thenReturn(List.of());
        when(profileRepository.findByAccount(creator)).thenReturn(Optional.empty());

        UserAdminService.UserAdminSummary updated = service.updateCrewRole(
                99L, 12L, 5L, CrewRole.CREW_CAPTAIN
        );

        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_CAPTAIN);
        assertThat(updated.crewMemberships()).singleElement().satisfies(summary -> {
            assertThat(summary.role()).isEqualTo(CrewRole.CREW_CAPTAIN);
            assertThat(summary.crewManager()).isTrue();
        });
    }

    @Test
    void currentCaptainMustBeReplacedInsteadOfDirectlyDemoted() {
        Account user = activeAccount(12L);
        CoreCrew crew = CoreCrew.builder().id(5L).name("Flexible Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_CAPTAIN);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));

        assertThatThrownBy(() -> service.updateCrewRole(99L, 12L, 5L, CrewRole.CREW_MEMBER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transfer");
        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_CAPTAIN);
    }

    @Test
    void eventManagerAccessIsIndependentFromCrewManagerRole() {
        Account developer = activeAccount(99L);
        Account user = activeAccount(12L);
        CoreCrew crew = CoreCrew.builder().id(5L).name("Flexible Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_MEMBER);
        CrewEventManagerAssignment assignment = CrewEventManagerAssignment.builder()
                .id(200L)
                .crew(crew)
                .account(user)
                .grantedByAccount(developer)
                .build();
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));
        when(eventManagerAssignmentRepository.findByCrewAndAccount(crew, user)).thenReturn(Optional.empty());
        when(eventManagerAssignmentRepository.save(any(CrewEventManagerAssignment.class))).thenReturn(assignment);
        when(eventManagerAssignmentRepository.findByAccountId(12L)).thenReturn(List.of(assignment));
        when(profileRepository.findByAccount(user)).thenReturn(Optional.empty());

        UserAdminService.UserAdminSummary updated = service.updateEventManager(99L, 12L, 5L, true);

        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_MEMBER);
        assertThat(updated.crewMemberships()).singleElement().satisfies(summary -> {
            assertThat(summary.role()).isEqualTo(CrewRole.CREW_MEMBER);
            assertThat(summary.eventManager()).isTrue();
        });
        verify(eventManagerAssignmentRepository).save(any(CrewEventManagerAssignment.class));
    }

    @Test
    void captainCanLoseManagerAccessWithoutLosingCaptainDesignation() {
        Account user = activeAccount(12L);
        CoreCrew crew = CoreCrew.builder().id(5L).name("Flexible Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_CAPTAIN);
        membership.setManagerAccess(true);
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));
        when(profileRepository.findByAccount(user)).thenReturn(Optional.empty());

        UserAdminService.UserAdminSummary updated = service.updateCrewManager(99L, 12L, 5L, false);

        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_CAPTAIN);
        assertThat(updated.crewMemberships()).singleElement().satisfies(summary -> {
            assertThat(summary.role()).isEqualTo(CrewRole.CREW_CAPTAIN);
            assertThat(summary.crewManager()).isFalse();
        });
    }

    @Test
    void captainCanLoseEventManagerAccessWithoutLosingCaptainDesignation() {
        Account developer = activeAccount(99L);
        Account user = activeAccount(12L);
        CoreCrew crew = CoreCrew.builder().id(5L).name("Flexible Crew").build();
        CrewMembership membership = activeMembership(100L, user, crew, CrewRole.CREW_CAPTAIN);
        CrewEventManagerAssignment assignment = CrewEventManagerAssignment.builder()
                .id(200L)
                .crew(crew)
                .account(user)
                .grantedByAccount(developer)
                .build();
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.findById(99L)).thenReturn(Optional.of(developer));
        when(accountRepository.findById(12L)).thenReturn(Optional.of(user));
        when(membershipRepository.findAllByAccount_IdAndStatus(12L, CrewMembershipStatus.ACTIVE))
                .thenReturn(List.of(membership));
        when(eventManagerAssignmentRepository.findByCrewAndAccount(crew, user))
                .thenReturn(Optional.of(assignment));
        when(eventManagerAssignmentRepository.findByAccountId(12L)).thenReturn(List.of());
        when(profileRepository.findByAccount(user)).thenReturn(Optional.empty());

        UserAdminService.UserAdminSummary updated = service.updateEventManager(99L, 12L, 5L, false);

        assertThat(membership.getRole()).isEqualTo(CrewRole.CREW_CAPTAIN);
        assertThat(updated.crewMemberships()).singleElement().satisfies(summary -> {
            assertThat(summary.role()).isEqualTo(CrewRole.CREW_CAPTAIN);
            assertThat(summary.eventManager()).isFalse();
        });
        verify(eventManagerAssignmentRepository).delete(assignment);
    }

    private Account activeAccount(Long id) {
        return Account.builder().id(id).status(AccountStatus.ACTIVE).build();
    }

    private CrewMembership activeMembership(
            Long id,
            Account account,
            CoreCrew crew,
            CrewRole role
    ) {
        return CrewMembership.builder()
                .id(id)
                .account(account)
                .crew(crew)
                .role(role)
                .status(CrewMembershipStatus.ACTIVE)
                .joinedAt(java.time.LocalDateTime.now())
                .build();
    }
}
