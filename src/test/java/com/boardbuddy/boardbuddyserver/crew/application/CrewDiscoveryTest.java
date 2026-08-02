package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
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

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrewDiscoveryTest {

    @Mock AccountRepository accountRepository;
    @Mock AccountProfileRepository profileRepository;
    @Mock CoreCrewRepository crewRepository;
    @Mock CrewMembershipRepository membershipRepository;
    @Mock MembershipApplicationRepository applicationRepository;
    @Mock ReservationBookingRepository bookingRepository;
    @Mock Clock clock;
    @InjectMocks CrewService service;

    @Test
    void listsApprovedActiveCrewsAndSupportsSchoolSearch() {
        Account account = Account.builder().id(7L).build();
        School school = School.builder().id(3L).name("한국대학교").build();
        CoreCrew crew = CoreCrew.builder()
                .id(11L)
                .name("Board Riders")
                .affiliatedSchool(school)
                .status(CrewStatus.ACTIVE)
                .approvalStatus(CrewApprovalStatus.APPROVED)
                .dailyCapacity(8)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPin("1234")
                .crewPinHash("hash")
                .build();

        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
        when(crewRepository.findAllByStatusAndApprovalStatusOrderByNameAsc(
                CrewStatus.ACTIVE,
                CrewApprovalStatus.APPROVED
        )).thenReturn(List.of(crew));
        when(membershipRepository.countByCrewAndStatus(
                crew,
                CrewMembershipStatus.ACTIVE
        )).thenReturn(4L);

        List<CrewService.CrewDiscoveryView> result = service.discoverCrews(account.getId(), "한국대");

        assertThat(result).singleElement().satisfies(view -> {
            assertThat(view.crewId()).isEqualTo(11L);
            assertThat(view.crewName()).isEqualTo("Board Riders");
            assertThat(view.schoolName()).isEqualTo("한국대학교");
            assertThat(view.memberCount()).isEqualTo(4);
        });
    }

    @Test
    void excludesCrewsThatDoNotMatchTheQuery() {
        Account account = Account.builder().id(7L).build();
        CoreCrew crew = CoreCrew.builder()
                .id(11L)
                .name("Board Riders")
                .status(CrewStatus.ACTIVE)
                .approvalStatus(CrewApprovalStatus.APPROVED)
                .dailyCapacity(8)
                .capacityLimited(true)
                .reservationPeriodLimitDays(7)
                .crewPin("1234")
                .crewPinHash("hash")
                .build();

        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
        when(crewRepository.findAllByStatusAndApprovalStatusOrderByNameAsc(
                CrewStatus.ACTIVE,
                CrewApprovalStatus.APPROVED
        )).thenReturn(List.of(crew));

        assertThat(service.discoverCrews(account.getId(), "unrelated")).isEmpty();
    }
}
