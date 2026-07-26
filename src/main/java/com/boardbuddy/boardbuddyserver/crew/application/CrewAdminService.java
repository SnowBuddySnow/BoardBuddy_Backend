package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CrewAdminService {

    private static final BCryptPasswordEncoder PIN_ENCODER = new BCryptPasswordEncoder();

    private final AccountRepository accountRepository;
    private final SchoolRepository schoolRepository;
    private final CoreCrewRepository crewRepository;
    private final SchoolManagementDeveloperAccess schoolManagementDeveloperAccess;

    @Transactional(readOnly = true)
    public AdminCrewData getAdminData(Long accountId) {
        requirePlatformAdmin(accountId);
        return new AdminCrewData(
                crewRepository.findAll().stream()
                        .sorted((left, right) -> left.getName().compareToIgnoreCase(right.getName()))
                        .toList(),
                schoolRepository.findAll().stream()
                        .sorted((left, right) -> left.getName().compareToIgnoreCase(right.getName()))
                        .toList()
        );
    }

    @Transactional
    public CoreCrew create(Long accountId, CreateCrewCommand command) {
        requirePlatformAdmin(accountId);

        String name = command.name().trim();
        if (crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCase(name)) {
            throw new IllegalStateException("A crew with this name already exists");
        }

        boolean hasOpeningPolicy = command.reservationOpenDay() != null
                || command.reservationOpenTime() != null
                || command.reservationOpenOffsetDays() != null;
        boolean hasCompleteOpeningPolicy = command.reservationOpenDay() != null
                && command.reservationOpenTime() != null
                && command.reservationOpenOffsetDays() != null;
        if (hasOpeningPolicy && !hasCompleteOpeningPolicy) {
            throw new IllegalArgumentException("Reservation opening day, time, and offset must be provided together");
        }

        return crewRepository.save(CoreCrew.builder()
                .name(name)
                .affiliatedSchool(null)
                .status(CrewStatus.INACTIVE)
                .reservationOpenDay(command.reservationOpenDay())
                .reservationOpenTime(command.reservationOpenTime())
                .reservationOpenOffsetDays(command.reservationOpenOffsetDays())
                // Season-house policies are configured separately after crew creation.
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPinHash(PIN_ENCODER.encode(command.pin()))
                .profileImageUrl(blankToNull(command.profileImageUrl()))
                .build());
    }

    @Transactional
    public School createSchool(Long accountId, CreateSchoolCommand command) {
        if (!schoolManagementDeveloperAccess.isDeveloper(accountId)) {
            throw new ForbiddenException("Developer account access is required to manage schools");
        }

        String name = command.name().trim();
        if (schoolRepository.existsByNameIgnoreCase(name)) {
            throw new IllegalStateException("A school with this name already exists");
        }

        return schoolRepository.save(School.builder().name(name).build());
    }

    private Account requirePlatformAdmin(Long accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (!account.isPlatformAdmin()) {
            throw new ForbiddenException("Platform administrator access is required");
        }
        return account;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record AdminCrewData(List<CoreCrew> crews, List<School> schools) { }

    public record CreateCrewCommand(
            String name,
            String pin,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            String profileImageUrl
    ) { }

    public record CreateSchoolCommand(String name) { }
}
