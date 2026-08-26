package com.boardbuddy.boardbuddyserver.account.domain

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest

@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:school-normalization;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1"
    ]
)
class SchoolNormalizationTest {

    @Resource
    private lateinit var accountRepository: AccountRepository

    @Resource
    private lateinit var accountProfileRepository: AccountProfileRepository

    @Resource
    private lateinit var crewRepository: CoreCrewRepository

    @Resource
    private lateinit var schoolRepository: SchoolRepository

    @Test
    fun accountSchoolAndCrewAffiliatedSchoolCanPointToSameSchool() {
        val school = schoolRepository.saveAndFlush(School(name = "KAIST"))
        val account = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val profile = accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Member",
                gender = ProfileGender.FEMALE,
                school = school,
                studentNumber = "20260001"
            )
        )
        val crew = crewRepository.saveAndFlush(
            CoreCrew(
                name = "KAIST Snow",
                affiliatedSchool = school,
                status = CrewStatus.ACTIVE,
                dailyCapacity = 10,
                capacityLimited = true,
                reservationPeriodLimitDays = 7,
                crewPin = "1234",
                crewPinHash = "hash"
            )
        )

        assertThat(profile.school?.id).isEqualTo(school.id)
        assertThat(crew.affiliatedSchool?.id).isEqualTo(school.id)
    }

    @Test
    fun accountSchoolAndCrewAffiliatedSchoolCanBeDifferentSchools() {
        val accountSchool = schoolRepository.saveAndFlush(School(name = "Account School"))
        val crewSchool = schoolRepository.saveAndFlush(School(name = "Crew School"))
        val account = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val profile = accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Member",
                gender = ProfileGender.FEMALE,
                school = accountSchool,
                studentNumber = "20260002"
            )
        )
        val crew = crewRepository.saveAndFlush(
            CoreCrew(
                name = "Mixed Crew",
                affiliatedSchool = crewSchool,
                status = CrewStatus.ACTIVE,
                dailyCapacity = 10,
                capacityLimited = true,
                reservationPeriodLimitDays = 7,
                crewPin = "1234",
                crewPinHash = "hash"
            )
        )

        assertThat(profile.school?.id).isEqualTo(accountSchool.id)
        assertThat(crew.affiliatedSchool?.id).isEqualTo(crewSchool.id)
        assertThat(profile.school?.id).isNotEqualTo(crew.affiliatedSchool?.id)
    }
}
