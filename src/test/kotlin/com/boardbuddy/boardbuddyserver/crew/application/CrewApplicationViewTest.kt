package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CrewApplicationViewTest {

    @Test
    fun managerViewIncludesStudentIdentityForEnrollmentRosterCheck() {
        val account = Account(
            userType = AccountType.KUSBF,
            universityVerificationStatus = UniversityVerificationStatus.VERIFIED
        )
        val school = School(name = "Roster University")
        val profile = AccountProfile(
            account = account,
            displayName = "Kim Student",
            school = school,
            studentNumber = "20260003",
            gender = ProfileGender.FEMALE
        )
        val application = MembershipApplication(
            account = account,
            crew = CoreCrew(
                name = "Roster Crew",
                dailyCapacity = 10,
                capacityLimited = true,
                reservationPeriodLimitDays = 7,
                crewPin = "1234",
                crewPinHash = "hash"
            ),
            status = MembershipApplicationStatus.PENDING
        )

        val view = CrewService.ApplicationView.from(application, profile)

        assertThat(view.userName).isEqualTo("Kim Student")
        assertThat(view.userType).isEqualTo("KUSBF")
        assertThat(view.schoolName).isEqualTo("Roster University")
        assertThat(view.studentId).isEqualTo("20260003")
        assertThat(view.universityVerificationStatus).isEqualTo("VERIFIED")
    }
}
