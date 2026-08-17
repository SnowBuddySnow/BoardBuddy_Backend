package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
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
        when(developerAccess.isDeveloper(99L)).thenReturn(true);
        when(accountRepository.searchForAdministration(org.mockito.ArgumentMatchers.eq("김보드"), any(Pageable.class)))
                .thenReturn(List.of(user));
        when(profileRepository.findByAccountIdIn(List.of(12L))).thenReturn(List.of(profile));

        List<UserAdminService.UserAdminSummary> result = service.search(99L, " 김보드 ", 25);

        assertThat(result).singleElement().satisfies(summary -> {
            assertThat(summary.accountId()).isEqualTo(12L);
            assertThat(summary.name()).isEqualTo("김보드");
            assertThat(summary.accountStatus()).isEqualTo(AccountStatus.ACTIVE);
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

    private Account activeAccount(Long id) {
        return Account.builder().id(id).status(AccountStatus.ACTIVE).build();
    }
}
