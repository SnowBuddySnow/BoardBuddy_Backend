package com.boardbuddy.boardbuddyserver.account.domain;

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:school-normalization;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1"
})
class SchoolNormalizationTest {

    @jakarta.annotation.Resource
    private AccountRepository accountRepository;

    @jakarta.annotation.Resource
    private AccountProfileRepository accountProfileRepository;

    @jakarta.annotation.Resource
    private CoreCrewRepository crewRepository;

    @jakarta.annotation.Resource
    private SchoolRepository schoolRepository;

    @Test
    void accountSchoolAndCrewAffiliatedSchoolCanPointToSameSchool() {
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("KAIST")
                .build());
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        AccountProfile profile = accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Member")
                .gender(ProfileGender.FEMALE)
                .phoneNumber("+821000000001")
                .school(school)
                .studentNumber("20260001")
                .build());
        CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                .name("KAIST Snow")
                .affiliatedSchool(school)
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(10)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPinHash("hash")
                .build());

        assertThat(profile.getSchool().getId()).isEqualTo(school.getId());
        assertThat(crew.getAffiliatedSchool().getId()).isEqualTo(school.getId());
    }

    @Test
    void accountSchoolAndCrewAffiliatedSchoolCanBeDifferentSchools() {
        School accountSchool = schoolRepository.saveAndFlush(School.builder()
                .name("Account School")
                .build());
        School crewSchool = schoolRepository.saveAndFlush(School.builder()
                .name("Crew School")
                .build());
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .build());
        AccountProfile profile = accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Member")
                .gender(ProfileGender.FEMALE)
                .phoneNumber("+821000000002")
                .school(accountSchool)
                .studentNumber("20260002")
                .build());
        CoreCrew crew = crewRepository.saveAndFlush(CoreCrew.builder()
                .name("Mixed Crew")
                .affiliatedSchool(crewSchool)
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(10)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPinHash("hash")
                .build());

        assertThat(profile.getSchool().getId()).isEqualTo(accountSchool.getId());
        assertThat(crew.getAffiliatedSchool().getId()).isEqualTo(crewSchool.getId());
        assertThat(profile.getSchool().getId()).isNotEqualTo(crew.getAffiliatedSchool().getId());
    }
}
