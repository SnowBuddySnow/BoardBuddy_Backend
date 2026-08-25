package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.application.AccountService;
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService;
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerificationService;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountControllerTest {

    @Mock AccountService accountService;
    @Mock FoundationJwtService jwtService;
    @Mock PhoneVerificationService phoneVerificationService;
    @Mock SchoolEmailVerificationService schoolEmailVerificationService;
    @InjectMocks AccountController controller;

    @Test
    void profileCompletionSucceedsWhenOptionalSchoolEmailDeliveryIsUnavailable() {
        long accountId = 17L;
        Account account = Account.builder()
                .id(accountId)
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.KUSBF)
                .universityVerificationStatus(UniversityVerificationStatus.NOT_VERIFIED)
                .build();
        AccountProfile profile = AccountProfile.builder()
                .accountId(accountId)
                .account(account)
                .displayName("Student")
                .email("student@university.ac.kr")
                .studentNumber("20260001")
                .gender(ProfileGender.FEMALE)
                .build();
        when(accountService.completeProfile(any(), any())).thenReturn(profile);
        when(schoolEmailVerificationService.startIfConfigured(accountId))
                .thenThrow(new SchoolEmailVerificationUnavailableException("SMTP unavailable"));
        when(jwtService.generateAccessToken(accountId)).thenReturn("access-token");
        when(jwtService.generateRefreshToken(accountId)).thenReturn("refresh-token");

        var response = controller.completeProfile(
                accountId,
                accountId,
                new AccountController.AccountProfileRequest(
                        AccountType.KUSBF,
                        "Student",
                        "student@university.ac.kr",
                        1L,
                        "20260001",
                        ProfileGender.FEMALE,
                        "010-1234-5678"
                )
        );

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getData().schoolEmailVerification()).isNull();
        assertThat(response.getBody().getData().universityVerificationStatus())
                .isEqualTo(UniversityVerificationStatus.NOT_VERIFIED);
    }

    @Test
    void profileCompletionReportsPendingWhenOptionalSchoolEmailWasStarted() {
        long accountId = 18L;
        Account account = Account.builder()
                .id(accountId)
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.KUSBF)
                .universityVerificationStatus(UniversityVerificationStatus.NOT_VERIFIED)
                .build();
        AccountProfile profile = AccountProfile.builder()
                .accountId(accountId)
                .account(account)
                .displayName("Student")
                .email("student@university.ac.kr")
                .studentNumber("20260002")
                .gender(ProfileGender.FEMALE)
                .build();
        var challenge = new SchoolEmailVerificationService.ChallengeStarted(
                "challenge-id",
                "st***@university.ac.kr",
                900,
                60,
                LocalDateTime.now().plusMinutes(15)
        );
        when(accountService.completeProfile(any(), any())).thenReturn(profile);
        when(schoolEmailVerificationService.startIfConfigured(accountId))
                .thenReturn(Optional.of(challenge));
        when(jwtService.generateAccessToken(accountId)).thenReturn("access-token");
        when(jwtService.generateRefreshToken(accountId)).thenReturn("refresh-token");

        var response = controller.completeProfile(
                accountId,
                accountId,
                new AccountController.AccountProfileRequest(
                        AccountType.KUSBF,
                        "Student",
                        "student@university.ac.kr",
                        1L,
                        "20260002",
                        ProfileGender.FEMALE,
                        "010-9876-5432"
                )
        );

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getData().universityVerificationStatus())
                .isEqualTo(UniversityVerificationStatus.PENDING);
        assertThat(response.getBody().getData().schoolEmailVerification().challengeId())
                .isEqualTo("challenge-id");
    }
}
