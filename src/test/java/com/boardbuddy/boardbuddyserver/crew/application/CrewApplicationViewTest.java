package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CrewApplicationViewTest {

    @Test
    void managerViewIncludesStudentIdentityForEnrollmentRosterCheck() {
        Account account = Account.builder()
                .userType(AccountType.KUSBF)
                .universityVerificationStatus(UniversityVerificationStatus.VERIFIED)
                .build();
        School school = School.builder()
                .name("Roster University")
                .build();
        AccountProfile profile = AccountProfile.builder()
                .account(account)
                .displayName("Kim Student")
                .school(school)
                .studentNumber("20260003")
                .gender(ProfileGender.FEMALE)
                .build();
        MembershipApplication application = MembershipApplication.builder()
                .account(account)
                .crew(CoreCrew.builder().name("Roster Crew").build())
                .status(MembershipApplicationStatus.PENDING)
                .build();

        CrewService.ApplicationView view = CrewService.ApplicationView.from(application, profile);

        assertThat(view.userName()).isEqualTo("Kim Student");
        assertThat(view.userType()).isEqualTo("KUSBF");
        assertThat(view.schoolName()).isEqualTo("Roster University");
        assertThat(view.studentId()).isEqualTo("20260003");
        assertThat(view.universityVerificationStatus()).isEqualTo("VERIFIED");
    }
}
