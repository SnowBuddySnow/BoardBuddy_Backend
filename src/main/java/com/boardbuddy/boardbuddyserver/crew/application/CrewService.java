package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication;
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CrewService {

    private static final BCryptPasswordEncoder PIN_ENCODER = new BCryptPasswordEncoder();

    private final AccountRepository accountRepository;
    private final AccountProfileRepository profileRepository;
    private final CoreCrewRepository crewRepository;
    private final CrewMembershipRepository membershipRepository;
    private final MembershipApplicationRepository applicationRepository;
    private final ReservationBookingRepository bookingRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public CrewView getCrew(Long accountId, Long crewId) {
        Account account = requireAccount(accountId);
        CoreCrew crew = requireCrew(crewId);
        CrewMembership currentMembership = membershipRepository
                .findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        List<CrewMembership> memberships = membershipRepository.findAllByCrewAndStatus(
                crew,
                CrewMembershipStatus.ACTIVE
        );
        String captainName = memberships.stream()
                .filter(membership -> membership.getRole() == CrewRole.CREW_CAPTAIN)
                .map(CrewMembership::getAccount)
                .map(profileRepository::findByAccount)
                .flatMap(java.util.Optional::stream)
                .map(AccountProfile::getDisplayName)
                .findFirst()
                .orElse("");
        return CrewView.from(crew, currentMembership, captainName, memberships.size());
    }

    @Transactional(readOnly = true)
    public List<MemberView> listMembers(Long accountId, Long crewId, boolean managersOnly) {
        requireCrewAccess(accountId, crewId);
        List<CrewMembership> memberships = membershipRepository.findAllByCrewAndStatus(
                requireCrew(crewId),
                CrewMembershipStatus.ACTIVE
        );
        if (managersOnly) {
            memberships = memberships.stream()
                    .filter(CrewMembership::hasManagerAccess)
                    .toList();
        }
        Map<Long, AccountProfile> profiles = profiles(memberships);
        return memberships.stream().map(membership -> MemberView.from(
                membership,
                profiles.get(membership.getAccount().getId())
        )).toList();
    }

    @Transactional(readOnly = true)
    public List<ApplicationView> listApplications(Long accountId, Long crewId) {
        CoreCrew crew = requireManagedCrew(accountId, crewId);
        return applicationRepository
                .findAllByCrewAndStatusOrderByCreatedAtAsc(crew, MembershipApplicationStatus.PENDING)
                .stream()
                .map(application -> ApplicationView.from(
                        application,
                        profileRepository.findByAccount(application.getAccount()).orElse(null)
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MyApplicationView> listMyApplications(Long accountId) {
        Account account = requireAccount(accountId);
        return applicationRepository.findAllByAccountOrderByCreatedAtDesc(account)
                .stream()
                .map(MyApplicationView::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<CrewDiscoveryView> discoverCrews(Long accountId, String query) {
        requireAccount(accountId);
        String normalizedQuery = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return crewRepository.findAllByStatusAndApprovalStatusOrderByNameAsc(
                        CrewStatus.ACTIVE,
                        CrewApprovalStatus.APPROVED
                ).stream()
                .filter(crew -> normalizedQuery.isEmpty()
                        || containsIgnoreCase(crew.getName(), normalizedQuery)
                        || containsIgnoreCase(crew.getPublicCode(), normalizedQuery)
                        || (crew.getAffiliatedSchool() != null
                        && containsIgnoreCase(crew.getAffiliatedSchool().getName(), normalizedQuery)))
                .map(crew -> CrewDiscoveryView.from(
                        crew,
                        membershipRepository.countByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE)
                ))
                .toList();
    }

    @Transactional
    public void apply(Long accountId, Long crewId, String pin) {
        Account account = requireAccount(accountId);
        CoreCrew crew = requireCrew(crewId);
        if (!crew.isActive()) throw new IllegalStateException("Crew is not active");
        if (!PIN_ENCODER.matches(pin, crew.getCrewPinHash())) {
            throw new IllegalArgumentException("Invalid crew PIN");
        }
        requireSchoolVerificationIfConfigured(account, crew);
        if (membershipRepository.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE).isPresent()) {
            throw new IllegalStateException("Account already belongs to a crew");
        }
        if (applicationRepository.existsByAccountAndCrewAndStatus(
                account,
                crew,
                MembershipApplicationStatus.PENDING
        )) {
            throw new IllegalStateException("A pending application already exists");
        }
        applicationRepository.save(MembershipApplication.builder()
                .account(account)
                .crew(crew)
                .status(MembershipApplicationStatus.PENDING)
                .build());
    }

    @Transactional
    public void withdrawApplication(Long accountId, Long applicationId) {
        Account account = requireAccount(accountId);
        MembershipApplication application = applicationRepository.findByIdAndAccount(applicationId, account)
                .orElseThrow(() -> new ResourceNotFoundException("Crew application not found"));
        application.cancel(LocalDateTime.now(clock));
    }

    @Transactional
    public void processApplication(Long accountId, Long crewId, Long applicationId, boolean approve) {
        CoreCrew crew = requireManagedCrew(accountId, crewId);
        Account processorAccount = requireAccount(accountId);
        CrewMembership processor = membershipRepository
                .findByAccountAndCrewAndStatus(processorAccount, crew, CrewMembershipStatus.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("Crew manager membership required"));
        MembershipApplication application = applicationRepository.findById(applicationId)
                .filter(item -> item.getCrew().getId().equals(crewId))
                .orElseThrow(() -> new ResourceNotFoundException("Crew application not found"));
        LocalDateTime now = LocalDateTime.now(clock);
        if (approve) {
            requireSchoolVerificationIfConfigured(application.getAccount(), crew);
            if (membershipRepository.findByAccountAndStatus(
                    application.getAccount(),
                    CrewMembershipStatus.ACTIVE
            ).isPresent()) {
                throw new IllegalStateException("Applicant already belongs to a crew");
            }
            CrewMembership membership = membershipRepository.save(CrewMembership.builder()
                    .account(application.getAccount())
                    .crew(crew)
                    .role(CrewRole.CREW_MEMBER)
                    .status(CrewMembershipStatus.ACTIVE)
                    .joinedAt(now)
                    .build());
            application.approve(processor, now);
        } else {
            application.reject(processor, now);
        }
    }

    @Transactional
    public void update(Long accountId, Long crewId, UpdateCrewCommand command) {
        CrewMembership actor = requireManagedMembership(accountId, crewId);
        CoreCrew crew = actor.getCrew();
        boolean captain = actor.getRole() == CrewRole.CREW_CAPTAIN;
        String updatedName = captain ? firstNonBlank(command.name(), command.crewName()) : null;
        crew.updateSettings(
                updatedName,
                command.reservationOpenDay(),
                command.reservationOpenTime(),
                command.reservationOpenOffsetDays(),
                command.reservationPeriodLimitDays(),
                command.dailyCapacity(),
                command.capacityLimited(),
                command.schoolVerificationRequired()
        );
    }

    @Transactional
    public String resetPin(Long accountId, Long crewId) {
        CoreCrew crew = requireCaptain(accountId, crewId).getCrew();
        String pin = CrewPinGenerator.generate();
        crew.resetPin(pin, PIN_ENCODER.encode(pin));
        return pin;
    }

    @Transactional
    public void promote(Long accountId, Long crewId, Long targetAccountId) {
        requireCaptain(accountId, crewId);
        CrewMembership target = membershipRepository.findByAccountAndCrewAndStatus(
                        requireAccount(targetAccountId),
                        requireCrew(crewId),
                        CrewMembershipStatus.ACTIVE
                )
                .orElseThrow(() -> new ResourceNotFoundException("Crew member not found"));
        target.setManagerAccess(true);
        if (target.getRole() != CrewRole.CREW_CAPTAIN) {
            target.changeRole(CrewRole.CREW_MANAGER);
        }
    }

    @Transactional
    public void demote(Long accountId, Long crewId, Long targetAccountId) {
        requireCaptain(accountId, crewId);
        CrewMembership target = membershipRepository.findByAccountAndCrewAndStatus(
                        requireAccount(targetAccountId),
                        requireCrew(crewId),
                        CrewMembershipStatus.ACTIVE
                )
                .orElseThrow(() -> new ResourceNotFoundException("Crew manager not found"));
        if (target.getRole() == CrewRole.CREW_CAPTAIN) {
            target.setManagerAccess(false);
            return;
        }
        target.setManagerAccess(false);
        target.changeRole(CrewRole.CREW_MEMBER);
    }

    @Transactional(readOnly = true)
    public List<UsageView> usage(Long accountId, Long crewId) {
        requireManagedCrew(accountId, crewId);
        Map<Long, Long> counts = bookingRepository
                .findAllByReservationDayCrewIdAndStatusNot(crewId, ReservationStatus.CANCELED)
                .stream()
                .filter(booking -> booking.getParticipantAccount() != null)
                .collect(Collectors.groupingBy(
                        booking -> booking.getParticipantAccount().getId(),
                        Collectors.counting()
                ));
        return listMembers(accountId, crewId, false).stream()
                .map(member -> new UsageView(
                        member.user_id(),
                        member.name(),
                        counts.getOrDefault(member.user_id(), 0L),
                        null
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public CalendarView calendar(Long accountId, Long crewId, LocalDate date, boolean includeMine) {
        requireCrewAccess(accountId, crewId);
        CoreCrew crew = requireCrew(crewId);
        List<ReservationBooking> monthBookings = bookingRepository
                .findAllByReservationDayCrewIdAndStatusNot(crewId, ReservationStatus.CANCELED)
                .stream()
                .filter(booking -> {
                    LocalDate reservationDate = booking.getReservationDay().getReservationDate();
                    return reservationDate.getYear() == date.getYear()
                            && reservationDate.getMonth() == date.getMonth();
                })
                .toList();
        Map<LocalDate, Long> confirmedByDate = monthBookings.stream()
                .filter(ReservationBooking::isConfirmed)
                .collect(Collectors.groupingBy(
                        booking -> booking.getReservationDay().getReservationDate(),
                        Collectors.counting()
                ));
        int capacity = Math.max(1, crew.getDailyCapacity());
        List<CalendarDayView> days = confirmedByDate.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new CalendarDayView(
                        entry.getKey(),
                        occupancy(entry.getValue(), capacity)
                ))
                .toList();
        List<CalendarReservationView> mine = includeMine
                ? monthBookings.stream()
                        .filter(booking -> booking.getParticipantAccount() != null
                                && booking.getParticipantAccount().getId().equals(accountId))
                        .map(CalendarReservationView::from)
                        .toList()
                : List.of();
        return new CalendarView(days, mine);
    }

    @Transactional(readOnly = true)
    public MyCalendarView myCalendar(Long accountId, Long crewId, LocalDate date) {
        CalendarView calendar = calendar(accountId, crewId, date, true);
        long usageCount = bookingRepository
                .findAllByParticipantAccountIdAndStatusNotOrderByReservationDayReservationDateAsc(
                        accountId,
                        ReservationStatus.CANCELED
                )
                .stream()
                .filter(booking -> booking.getReservationDay().getCrew().getId().equals(crewId))
                .count();
        return new MyCalendarView(calendar.my_reservations(), usageCount);
    }

    private String occupancy(long confirmedCount, int capacity) {
        double ratio = (double) confirmedCount / capacity;
        if (ratio >= 0.8) return "HIGH";
        if (ratio >= 0.5) return "MEDIUM";
        return "LOW";
    }

    private Map<Long, AccountProfile> profiles(List<CrewMembership> memberships) {
        return memberships.stream()
                .map(CrewMembership::getAccount)
                .map(profileRepository::findByAccount)
                .flatMap(java.util.Optional::stream)
                .collect(Collectors.toMap(AccountProfile::getAccountId, Function.identity()));
    }

    private void requireCrewAccess(Long accountId, Long crewId) {
        Account account = requireAccount(accountId);
        CoreCrew crew = requireCrew(crewId);
        if (!crew.isActive() && membershipRepository
                .findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE)
                .isEmpty()) {
            throw new ForbiddenException("Crew access is required");
        }
    }

    private CoreCrew requireManagedCrew(Long accountId, Long crewId) {
        return requireManagedMembership(accountId, crewId).getCrew();
    }

    private CrewMembership requireManagedMembership(Long accountId, Long crewId) {
        CrewMembership membership = membershipRepository.findByAccountAndCrewAndStatus(
                        requireAccount(accountId),
                        requireCrew(crewId),
                        CrewMembershipStatus.ACTIVE
                )
                .orElseThrow(() -> new ForbiddenException("Crew manager membership required"));
        if (!membership.hasManagerAccess()) {
            throw new ForbiddenException("Crew manager membership required");
        }
        return membership;
    }

    private CrewMembership requireCaptain(Long accountId, Long crewId) {
        CrewMembership membership = membershipRepository.findByAccountAndCrewAndStatus(
                        requireAccount(accountId),
                        requireCrew(crewId),
                        CrewMembershipStatus.ACTIVE
                )
                .orElseThrow(() -> new ForbiddenException("Crew captain membership required"));
        if (membership.getRole() != CrewRole.CREW_CAPTAIN) {
            throw new ForbiddenException("Crew captain membership required");
        }
        return membership;
    }

    private Account requireAccount(Long id) {
        return accountRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    private CoreCrew requireCrew(Long id) {
        return crewRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
    }

    private String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) return first;
        return second != null && !second.isBlank() ? second : null;
    }

    private boolean containsIgnoreCase(String value, String normalizedQuery) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedQuery);
    }

    private void requireSchoolVerificationIfConfigured(Account account, CoreCrew crew) {
        if (crew.isSchoolVerificationRequired()
                && account.getUniversityVerificationStatus() != UniversityVerificationStatus.VERIFIED) {
            throw new IllegalStateException("School verification is required to join this crew");
        }
    }

    public record UpdateCrewCommand(
            String name,
            String crewName,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            Integer reservationPeriodLimitDays,
            Integer dailyCapacity,
            Boolean capacityLimited,
            Boolean schoolVerificationRequired
    ) { }

    public record CrewView(
            Long crewId,
            Long crew_id,
            String crewCode,
            String crewName,
            String name,
            String univ,
            String status,
            String role,
            String crewPin,
            DayOfWeek reservation_day,
            LocalTime reservation_time,
            Integer reservation_offset,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            Integer reservationPeriodLimitDays,
            Integer dailyCapacity,
            LocalDateTime created_at,
            LocalDateTime updated_at,
            String president_name,
            int member_count,
            String profile_image_url,
            boolean isCapacityLimited,
            boolean kusbfAssociated,
            boolean seasonHouseActive,
            boolean schoolVerificationRequired
    ) {
        static CrewView from(CoreCrew crew, CrewMembership membership, String captainName, int memberCount) {
            return new CrewView(
                    crew.getId(), crew.getId(), crew.getPublicCode(), crew.getName(), crew.getName(),
                    crew.getAffiliatedSchool() == null ? "" : crew.getAffiliatedSchool().getName(),
                    crew.getStatus().name(),
                    membership == null ? null : membership.getRole().name(),
                    membership != null && membership.getRole() == CrewRole.CREW_CAPTAIN
                            ? crew.getCrewPin()
                            : null,
                    crew.getReservationOpenDay(), crew.getReservationOpenTime(), crew.getReservationOpenOffsetDays(),
                    crew.getReservationOpenDay(), crew.getReservationOpenTime(), crew.getReservationOpenOffsetDays(),
                    crew.getReservationPeriodLimitDays(), crew.getDailyCapacity(),
                    crew.getCreatedAt(), crew.getUpdatedAt(), captainName, memberCount,
                    crew.getProfileImageUrl(), Boolean.TRUE.equals(crew.getCapacityLimited()),
                    crew.isKusbfAssociated(), crew.isSeasonHouseActive(), crew.isSchoolVerificationRequired()
            );
        }
    }

    public record MemberView(Long user_id, String user_code, String name, String student_id, String role) {
        static MemberView from(CrewMembership membership, AccountProfile profile) {
            return new MemberView(
                    membership.getAccount().getId(),
                    membership.getAccount().getPublicCode(),
                    profile == null ? "" : profile.getDisplayName(),
                    profile == null || profile.getStudentNumber() == null ? "" : profile.getStudentNumber(),
                    membership.getRole().name()
            );
        }
    }

    public record ApplicationView(
            Long applicationId,
            String applicationCode,
            Long userId,
            String userCode,
            String userName,
            String userType,
            String schoolName,
            String studentId,
            String universityVerificationStatus,
            String profileImageUrl,
            String status,
            LocalDateTime created_at
    ) {
        static ApplicationView from(MembershipApplication application, AccountProfile profile) {
            return new ApplicationView(
                    application.getId(),
                    application.getPublicCode(),
                    application.getAccount().getId(),
                    application.getAccount().getPublicCode(),
                    profile == null ? "" : profile.getDisplayName(),
                    application.getAccount().getUserType().name(),
                    profile == null || profile.getSchool() == null ? "" : profile.getSchool().getName(),
                    profile == null || profile.getStudentNumber() == null ? "" : profile.getStudentNumber(),
                    application.getAccount().getUniversityVerificationStatus().name(),
                    null,
                    application.getStatus().name(),
                    application.getCreatedAt()
            );
        }
    }

    public record MyApplicationView(
            Long application_id,
            String application_code,
            Long crew_id,
            String crew_code,
            String crew_name,
            String status,
            LocalDateTime created_at,
            LocalDateTime processed_at
    ) {
        static MyApplicationView from(MembershipApplication application) {
            return new MyApplicationView(
                    application.getId(),
                    application.getPublicCode(),
                    application.getCrew().getId(),
                    application.getCrew().getPublicCode(),
                    application.getCrew().getName(),
                    application.getStatus().name(),
                    application.getCreatedAt(),
                    application.getProcessedAt()
            );
        }
    }

    public record CrewDiscoveryView(
            Long crewId,
            String crewCode,
            String crewName,
            Long schoolId,
            String schoolName,
            long memberCount,
            String profileImageUrl,
            boolean schoolVerificationRequired
    ) {
        static CrewDiscoveryView from(CoreCrew crew, long memberCount) {
            return new CrewDiscoveryView(
                    crew.getId(),
                    crew.getPublicCode(),
                    crew.getName(),
                    crew.getAffiliatedSchool() == null ? null : crew.getAffiliatedSchool().getId(),
                    crew.getAffiliatedSchool() == null ? null : crew.getAffiliatedSchool().getName(),
                    memberCount,
                    crew.getProfileImageUrl(),
                    crew.isSchoolVerificationRequired()
            );
        }
    }

    public record UsageView(Long user_id, String name, long usage_count, String profile_image_url) { }

    public record CalendarDayView(LocalDate date, String occupancy_status) { }

    public record CalendarReservationView(
            LocalDate date,
            String status,
            Long reservation_id,
            String reservation_code,
            Integer waiting_order,
            boolean teaching
    ) {
        static CalendarReservationView from(ReservationBooking booking) {
            return new CalendarReservationView(
                    booking.getReservationDay().getReservationDate(),
                    booking.getStatus().name().toLowerCase(),
                    booking.getId(),
                    booking.getPublicCode(),
                    booking.getWaitlistPosition(),
                    Boolean.TRUE.equals(booking.getTeachingRequested())
            );
        }
    }

    public record CalendarView(
            List<CalendarDayView> calendar,
            List<CalendarReservationView> my_reservations
    ) { }

    public record MyCalendarView(
            List<CalendarReservationView> my_reservations,
            long usage_count
    ) { }
}
