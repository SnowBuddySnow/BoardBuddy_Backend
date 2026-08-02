package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrewServicePinTest {

    @Mock AccountRepository accountRepository;
    @Mock AccountProfileRepository profileRepository;
    @Mock CoreCrewRepository crewRepository;
    @Mock CrewMembershipRepository membershipRepository;
    @Mock MembershipApplicationRepository applicationRepository;
    @Mock ReservationBookingRepository bookingRepository;
    @Mock Clock clock;
    @InjectMocks CrewService service;

    @Test
    void captainCanViewCurrentPin() {
        Fixture fixture = prepare(CrewRole.CREW_CAPTAIN);
        prepareView(fixture);

        CrewService.CrewView view = service.getCrew(fixture.account().getId(), fixture.crew().getId());

        assertThat(view.crewPin()).isEqualTo("1234");
    }

    @Test
    void managerCannotViewCurrentPin() {
        Fixture fixture = prepare(CrewRole.CREW_MANAGER);
        prepareView(fixture);

        CrewService.CrewView view = service.getCrew(fixture.account().getId(), fixture.crew().getId());

        assertThat(view.crewPin()).isNull();
    }

    @Test
    void captainCanResetPinToValidServerGeneratedValue() {
        Fixture fixture = prepare(CrewRole.CREW_CAPTAIN);

        String pin = service.resetPin(fixture.account().getId(), fixture.crew().getId());

        assertThat(pin).matches("\\d{4}");
        assertThat(fixture.crew().getCrewPin()).isEqualTo(pin);
        assertThat(new BCryptPasswordEncoder().matches(pin, fixture.crew().getCrewPinHash())).isTrue();
    }

    @Test
    void managerCannotResetPin() {
        Fixture fixture = prepare(CrewRole.CREW_MANAGER);

        assertThatThrownBy(() -> service.resetPin(fixture.account().getId(), fixture.crew().getId()))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("captain");
    }

    private Fixture prepare(CrewRole role) {
        Account account = Account.builder().id(7L).build();
        CoreCrew crew = CoreCrew.builder()
                .id(11L)
                .name("Test Crew")
                .status(CrewStatus.ACTIVE)
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPin("1234")
                .crewPinHash(new BCryptPasswordEncoder().encode("1234"))
                .build();
        CrewMembership membership = CrewMembership.builder()
                .account(account)
                .crew(crew)
                .role(role)
                .status(CrewMembershipStatus.ACTIVE)
                .build();

        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
        when(crewRepository.findById(crew.getId())).thenReturn(Optional.of(crew));
        when(membershipRepository.findByAccountAndCrewAndStatus(
                account,
                crew,
                CrewMembershipStatus.ACTIVE
        )).thenReturn(Optional.of(membership));
        return new Fixture(account, crew, membership);
    }

    private void prepareView(Fixture fixture) {
        when(membershipRepository.findAllByCrewAndStatus(
                fixture.crew(),
                CrewMembershipStatus.ACTIVE
        )).thenReturn(List.of(fixture.membership()));
        if (fixture.membership().getRole() == CrewRole.CREW_CAPTAIN) {
            when(profileRepository.findByAccount(fixture.account())).thenReturn(Optional.empty());
        }
    }

    private record Fixture(Account account, CoreCrew crew, CrewMembership membership) {
    }
}
