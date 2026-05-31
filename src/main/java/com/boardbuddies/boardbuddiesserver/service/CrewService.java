package com.boardbuddies.boardbuddiesserver.service;

import com.boardbuddies.boardbuddiesserver.domain.*;
import com.boardbuddies.boardbuddiesserver.dto.crew.*;
import com.boardbuddies.boardbuddiesserver.repository.CrewRepository;
import com.boardbuddies.boardbuddiesserver.repository.ReservationRepository;
import com.boardbuddies.boardbuddiesserver.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.security.access.AccessDeniedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 크루 관련 서비스
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrewService {

    private final CrewRepository crewRepository;
    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationService reservationService;
    private final FileStorageService fileStorageService;

    /**
     * 크루 생성
     * 
     * @param userId  생성자 ID (자동으로 PRESIDENT가 됨)
     * @param request 크루 생성 요청
     * @return 생성된 크루 정보
     */
    @Transactional
    public CrewCreateResponse createCrew(Long userId, CrewCreateRequest request) {
        if (userId == null) {
            throw new IllegalArgumentException("User ID must not be null");
        }
        // 생성자 조회
        User president = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));

        // 예약 요일 변환 (String → DayOfWeek, Optional)
        DayOfWeek reservationDay = request.getReservationDay() != null
                ? DayOfWeek.valueOf(request.getReservationDay())
                : null;

        // 예약 시간 변환 (String → LocalTime, Optional)
        LocalTime reservationTime = request.getReservationTime() != null
                ? LocalTime.parse(request.getReservationTime())
                : null;

        // 크루 생성
        Crew crew = Crew.builder()
                .name(request.getCrewName())
                .univ(request.getUniv())
                .reservationDay(reservationDay)
                .reservationTime(reservationTime)
                .reservationOffset(request.getReservationOffset())
                .status("ACTIVE")
                .crewPIN(request.getCrewPIN())
                .dailyCapacity(request.getDailyCapacity() != null ? request.getDailyCapacity() : 20)
                .build();

        crew = crewRepository.save(crew);

        // 생성자를 PRESIDENT로 설정
        president.joinCrew(crew, Role.PRESIDENT);

        log.info("크루 생성 완료: crewId={}, presidentId={}", crew.getId(), userId);

        // 운영진 목록 수집 (회장 + 매니저)
        Set<User> allManagers = new HashSet<>();
        allManagers.add(president); // 회장 추가

        // 운영진 설정 (manager_list가 있는 경우)
        if (request.getManagerList() != null && !request.getManagerList().isEmpty()) {
            Set<User> managers = assignManagers(crew, president, request.getManagerList());
            allManagers.addAll(managers); // 매니저 추가
        }

        return CrewCreateResponse.from(crew, allManagers);
    }

    /**
     * 모든 크루 목록 조회
     * 
     * @return 크루 목록
     */
    @Transactional(readOnly = true)
    public List<CrewListResponse> getAllCrews() {
        List<Crew> crews = crewRepository.findAll();

        // 모든 회장(PRESIDENT) 조회
        List<User> presidents = userRepository.findAllByRole(Role.PRESIDENT);

        // crewId -> presidentId 맵 생성
        java.util.Map<Long, Long> crewPresidentMap = presidents.stream()
                .filter(user -> user.getCrew() != null)
                .collect(Collectors.toMap(
                        user -> user.getCrew().getId(),
                        User::getId,
                        (existing, replacement) -> existing // 중복 시 기존 값 유지
                ));

        return crews.stream()
                .map(crew -> {
                    Long presidentId = crewPresidentMap.get(crew.getId());
                    return CrewListResponse.from(crew, presidentId);
                })
                .collect(Collectors.toList());
    }

    /**
     * 크루 상세 정보 조회
     * 
     * @param crewId 크루 ID
     * @return 크루 상세 정보
     */
    @Transactional(readOnly = true)
    public CrewDetailResponse getCrewDetail(Long crewId) {
        if (crewId == null) {
            throw new IllegalArgumentException("Crew ID must not be null");
        }
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("해당 크루를 찾을 수 없습니다."));

        // 조회: 회장 정보
        User president = userRepository.findByCrewAndRole(crew, Role.PRESIDENT)
                .orElseThrow(() -> new RuntimeException("크루 회장을 찾을 수 없습니다."));

        // 조회: 부원 수 (회장 포함)
        int memberCount = (int) userRepository.countByCrew(crew);

        return CrewDetailResponse.from(crew, president.getName(), memberCount);
    }

    /**
     * 크루 정보 수정 (Integrated)
     * - Name: PRESIDENT only
     * - Policy (PIN, Capacity, Time/Day): PRESIDENT or MANAGER
     *
     * @param userId  현재 로그인한 사용자 ID
     * @param crewId  크루 ID
     * @param request 수정 요청
     */
    @Transactional
    public void updateCrewInfo(Long userId, Long crewId, CrewInfoUpdateRequest request) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }
        Crew crew = crewRepository.findById(crewId).orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));
        User user = userRepository.findById(userId).orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 기본 권한 확인 (운영진 이상 또는 DEV)
        if ((!user.getCrew().equals(crew) || !user.getRole().isAtLeast(Role.MANAGER)) && !user.getRole().isDev()) {
            throw new AccessDeniedException("수정 권한이 없습니다.");
        }

        // 1. 크루 이름 수정 (PRESIDENT or DEV)
        if (request.getCrewName() != null) {
            if (!user.getRole().isAtLeast(Role.PRESIDENT) && !user.getRole().isDev()) {
                throw new AccessDeniedException("크루 이름 수정은 회장만 가능합니다.");
            }
            crew.updateName(request.getCrewName());
        }

        // 2. 정책 수정 (PIN, 요일, 시간, 오프셋, 인원) - PRESIDENT or MANAGER (Already checked above)
        // PIN 수정
        if (request.getCrewPIN() != null) {
            crew.updateCrewPIN(request.getCrewPIN());
        }
        // 예약 오픈 시작 요일 수정
        if (request.getReservationDay() != null && !request.getReservationDay().isBlank()) {
            DayOfWeek dayOfWeek = DayOfWeek.valueOf(request.getReservationDay());
            crew.updateReservationDay(dayOfWeek);
        }
        // 시간 수정
        if (request.getReservationTime() != null) {
            crew.updateReservationTime(LocalTime.parse(request.getReservationTime()));
        }
        // 예약 오픈 오프셋 수정
        if (request.getReservationOffset() != null) {
            crew.updateReservationOffset(request.getReservationOffset());
        }
        // 인원 수정
        if (request.getDailyCapacity() != null) {
            crew.updateDailyCapacity(request.getDailyCapacity());
            reservationService.promoteWaitingUsers(crew);
        }
        // 시즌방 제한 여부 수정
        if (request.getIsCapacityLimited() != null) {
            crew.updateCapacityLimit(request.getIsCapacityLimited());
            // 제한 해제 시 대기 중인 사용자들을 모두 승격
            if (!request.getIsCapacityLimited()) {
                reservationService.promoteWaitingUsers(crew);
            }
        }
        // 예약 기간 제한 일수 수정
        if (request.getReservationPeriodLimitDays() != null) {
            crew.updateReservationPeriodLimitDays(request.getReservationPeriodLimitDays());
        }

        log.info("크루 정보 수정 완료: crewId={}, updatedBy={}", crewId, userId);
    }

    /**
     * 운영진 목록 수정 (PRESIDENT or DEV)
     *
     * @param userId  현재 로그인한 사용자 ID
     * @param crewId  크루 ID
     * @param request 운영진 수정 요청
     */
    @Transactional
    public void updateCrewManagers(Long userId, Long crewId, CrewManagerUpdateRequest request) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }
        Crew crew = crewRepository.findById(crewId).orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));
        User user = userRepository.findById(userId).orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (PRESIDENT or DEV)
        if (!user.getRole().isAtLeast(Role.PRESIDENT) && !user.getRole().isDev()) {
            throw new AccessDeniedException("운영진 수정은 회장만 가능합니다.");
        }

        if (request.getManagerList() != null) {
            // 회장 찾기
            User president = userRepository.findByCrewAndRole(crew, Role.PRESIDENT)
                    .orElseThrow(() -> new EntityNotFoundException("크루 회장을 찾을 수 없습니다."));

            // 기존 운영진 조회
            List<User> existingManagers = userRepository.findAllByCrewAndRole(crew, Role.MANAGER);
            Set<String> newManagerStudentIds = request.getManagerList();

            // 1. 목록에서 제외된 운영진 강등 (MANAGER -> MEMBER)
            for (User manager : existingManagers) {
                if (!newManagerStudentIds.contains(manager.getStudentId())) {
                    manager.updateRole(Role.MEMBER); // 강등
                    log.info("운영진 해제(강등): crewId={}, userId={}", crewId, manager.getId());
                }
            }

            // 2. 새로운 운영진 지정 (MEMBER/TEMP -> MANAGER)
            assignManagers(crew, president, newManagerStudentIds);
        }

        log.info("크루 운영진 목록 수정 완료: crewId={}, updatedBy={}", crewId, userId);
    }

    /**
     * 크루 삭제
     * 
     * @param userId  현재 로그인한 사용자 ID
     * @param crewId  크루 ID
     * @param request 삭제 요청 (PIN 확인용)
     */
    @Transactional
    public void deleteCrew(Long userId, Long crewId, CrewDeleteRequest request) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }
        // 크루 조회
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("해당 크루를 찾을 수 없습니다."));

        // 사용자 조회 및 권한 확인 (PRESIDENT or DEV)
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));

        if ((!user.getCrew().equals(crew) || !user.getRole().isAtLeast(Role.PRESIDENT)) && !user.getRole().isDev()) {
            throw new RuntimeException("크루 삭제 권한이 없습니다.");
        }

        // PIN 확인
        if (!crew.verifyPIN(request.getCrewPIN())) {
            throw new RuntimeException("PIN이 일치하지 않습니다.");
        }

        // 크루 소속 모든 회원 조회 (최적화)
        List<User> members = userRepository.findAllByCrew(crew);

        for (User member : members) {
            member.leaveCrew();
        }

        // 크루 삭제
        crewRepository.delete(crew);

        log.info("크루 삭제 완료: crewId={}, deletedBy={}", crewId, userId);
    }

    /**
     * 부원별 시즌방 사용 통계 조회
     * 
     * @param userId 현재 로그인한 사용자 ID
     * @param crewId 크루 ID
     * @return 부원별 사용 횟수 리스트
     */
    @Transactional(readOnly = true)
    public List<MemberUsageResponse> getMemberUsageStatistics(Long userId, Long crewId) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }

        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (PRESIDENT or MANAGER or DEV)
        if ((!user.getCrew().equals(crew) || !user.getRole().isAtLeast(Role.MANAGER)) && !user.getRole().isDev()) {
            throw new AccessDeniedException("부원 사용 통계 조회 권한이 없습니다.");
        }

        return reservationRepository.findUsageCountsByCrew(crew);
    }

    /**
     * 운영진 목록 조회 (PRESIDENT + MANAGER)
     * 
     * @param userId 현재 로그인한 사용자 ID
     * @param crewId 크루 ID
     * @return 운영진 목록
     */
    @Transactional(readOnly = true)
    public List<ManagerResponse> getManagers(Long userId, Long crewId) {
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (해당 크루의 멤버면 조회 가능, DEV는 모든 크루 조회 가능)
        if (!user.getCrew().equals(crew) && !user.getRole().isDev()) {
            throw new AccessDeniedException("운영진 목록 조회 권한이 없습니다.");
        }

        List<ManagerResponse> managers = new java.util.ArrayList<>();

        // 회장 추가
        userRepository.findByCrewAndRole(crew, Role.PRESIDENT)
                .ifPresent(president -> managers.add(ManagerResponse.from(president)));

        // 매니저 추가
        userRepository.findAllByCrewAndRole(crew, Role.MANAGER).stream()
                .map(ManagerResponse::from)
                .forEach(managers::add);

        return managers;
    }

    /**
     * 일반 부원 목록 조회 (MEMBER only)
     * 
     * @param userId 현재 로그인한 사용자 ID
     * @param crewId 크루 ID
     * @return 일반 부원 목록
     */
    @Transactional(readOnly = true)
    public List<ManagerResponse> getMembers(Long userId, Long crewId) {
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (해당 크루의 멤버면 조회 가능, DEV는 모든 크루 조회 가능)
        if (!user.getCrew().equals(crew) && !user.getRole().isDev()) {
            throw new AccessDeniedException("부원 목록 조회 권한이 없습니다.");
        }

        return userRepository.findAllByCrewAndRole(crew, Role.MEMBER).stream()
                .map(ManagerResponse::from)
                .collect(Collectors.toList());
    }

    /**
     * 운영진 추가 (MEMBER → MANAGER)
     * 
     * @param userId       현재 로그인한 사용자 ID (PRESIDENT만 가능)
     * @param crewId       크루 ID
     * @param targetUserId 추가할 부원의 user ID
     */
    @Transactional
    public void addManager(Long userId, Long crewId, Long targetUserId) {
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User president = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (PRESIDENT or DEV)
        if ((!president.getCrew().equals(crew) || !president.getRole().isAtLeast(Role.PRESIDENT)) && !president.getRole().isDev()) {
            throw new AccessDeniedException("운영진 추가는 회장만 가능합니다.");
        }

        // 대상 사용자 조회
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new EntityNotFoundException("해당 사용자를 찾을 수 없습니다."));

        // 해당 크루 소속인지 확인
        if (!targetUser.getCrew().equals(crew)) {
            throw new IllegalArgumentException("해당 사용자는 이 크루의 부원이 아닙니다.");
        }

        // 이미 운영진인지 확인
        if (targetUser.getRole() == Role.MANAGER || targetUser.getRole() == Role.PRESIDENT) {
            throw new IllegalArgumentException("이미 운영진입니다.");
        }

        // MEMBER → MANAGER 승격
        targetUser.updateRole(Role.MANAGER);
        log.info("운영진 추가 완료: crewId={}, targetUserId={}, studentId={}", crewId, targetUserId, targetUser.getStudentId());
    }

    /**
     * 운영진 삭제 (MANAGER → MEMBER)
     * 
     * @param userId       현재 로그인한 사용자 ID (PRESIDENT만 가능)
     * @param crewId       크루 ID
     * @param targetUserId 삭제할 운영진의 user ID
     */
    @Transactional
    public void removeManager(Long userId, Long crewId, Long targetUserId) {
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User president = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (PRESIDENT or DEV)
        if ((!president.getCrew().equals(crew) || !president.getRole().isAtLeast(Role.PRESIDENT)) && !president.getRole().isDev()) {
            throw new AccessDeniedException("운영진 삭제는 회장만 가능합니다.");
        }

        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new EntityNotFoundException("해당 사용자를 찾을 수 없습니다."));

        // 해당 크루 소속인지 확인
        if (!targetUser.getCrew().equals(crew)) {
            throw new IllegalArgumentException("해당 사용자는 이 크루의 소속이 아닙니다.");
        }

        // MANAGER만 삭제 가능 (회장은 삭제 불가)
        if (targetUser.getRole() != Role.MANAGER) {
            throw new IllegalArgumentException("운영진(MANAGER)만 삭제할 수 있습니다.");
        }

        // MANAGER → MEMBER 강등
        targetUser.joinCrew(crew, Role.MEMBER);
        log.info("운영진 삭제 완료: crewId={}, userId={}", crewId, targetUserId);
    }

    /**
     * 회장 변경 (PRESIDENT → 다른 부원)
     *
     * @param userId       현재 로그인한 사용자 ID (현 회장)
     * @param crewId       크루 ID
     * @param targetUserId 새 회장으로 지정할 부원의 user ID
     */
    @Transactional
    public void changePresident(Long userId, Long crewId, Long targetUserId) {
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User currentPresident = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (현재 회장 or DEV)
        if ((!currentPresident.getCrew().equals(crew) || !currentPresident.getRole().isAtLeast(Role.PRESIDENT)) && !currentPresident.getRole().isDev()) {
            throw new AccessDeniedException("회장 변경은 회장만 가능합니다.");
        }

        // 자기 자신을 대상자로 지정한 경우
        if (userId.equals(targetUserId)) {
            throw new IllegalArgumentException("자기 자신에게는 회장을 위임할 수 없습니다.");
        }

        // 새 회장 대상 사용자 조회
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new EntityNotFoundException("해당 사용자를 찾을 수 없습니다."));

        // 동일 크루 소속인지 확인
        if (!targetUser.getCrew().equals(crew)) {
            throw new IllegalArgumentException("해당 사용자는 이 크루의 부원이 아닙니다.");
        }

        // 현재 회장을 MANAGER로 강등
        currentPresident.updateRole(Role.MANAGER);

        // 대상 사용자를 PRESIDENT로 승격
        targetUser.updateRole(Role.PRESIDENT);

        log.info("회장 변경 완료: crewId={}, oldPresidentId={}, newPresidentId={}", crewId, userId, targetUserId);
    }

    /**
     * 부원 삭제 (크루에서 제거)
     * 
     * @param userId       현재 로그인한 사용자 ID (MANAGER 이상)
     * @param crewId       크루 ID
     * @param targetUserId 삭제할 부원의 user ID
     */
    @Transactional
    public void removeMember(Long userId, Long crewId, Long targetUserId) {
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        User manager = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        // 권한 확인 (해당 크루의 MANAGER 이상 or DEV)
        if ((!manager.getCrew().equals(crew) || !manager.getRole().isAtLeast(Role.MANAGER)) && !manager.getRole().isDev()) {
            throw new AccessDeniedException("부원 삭제 권한이 없습니다.");
        }

        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new EntityNotFoundException("해당 사용자를 찾을 수 없습니다."));

        // 해당 크루 소속인지 확인
        if (!targetUser.getCrew().equals(crew)) {
            throw new IllegalArgumentException("해당 사용자는 이 크루의 부원이 아닙니다.");
        }

        // 운영진은 삭제 불가 (운영진 삭제는 별도 API 사용)
        if (targetUser.getRole() == Role.MANAGER || targetUser.getRole() == Role.PRESIDENT) {
            throw new IllegalArgumentException("운영진은 부원 삭제 API로 삭제할 수 없습니다.");
        }

        // 크루에서 제거
        targetUser.leaveCrew();
        log.info("부원 삭제 완료: crewId={}, targetUserId={}, studentId={}", crewId, targetUserId, targetUser.getStudentId());
    }

    /**
     * 운영진 지정
     * 
     * @param crew              크루
     * @param president         크루 회장 (PRESIDENT로 이미 설정됨, 중복 처리 방지용)
     * @param managerStudentIds 운영진 학번 리스트
     * @return 지정된 운영진 목록
     */
    private Set<User> assignManagers(Crew crew, User president, Set<String> managerStudentIds) {
        Set<User> managers = new HashSet<>();

        // 회장 본인이 manager_list에 있는지 확인
        Set<String> studentIdsToProcess = managerStudentIds;
        if (managerStudentIds.contains(president.getStudentId())) {
            log.info("회장 본인(학번: {})은 manager_list에서 제외됩니다. (이미 PRESIDENT로 설정됨)",
                    president.getStudentId());
            // 회장이 포함된 경우에만 새로운 Set 생성
            studentIdsToProcess = new HashSet<>(managerStudentIds);
            studentIdsToProcess.remove(president.getStudentId());
        }

        for (String studentId : studentIdsToProcess) {
            // 학교 + 학번으로 사용자 조회 (유니크)
            User user = userRepository.findBySchoolAndStudentId(crew.getUniv(), studentId)
                    .orElseThrow(() -> new RuntimeException(
                            crew.getUniv() + " 소속 학번 " + studentId + "에 해당하는 사용자를 찾을 수 없습니다."));

            // 회원가입 완료 여부 확인
            if (!user.getIsRegistered()) {
                log.warn("사용자 {}는 회원가입이 완료되지 않았습니다.", studentId);
                throw new IllegalArgumentException("학번 " + studentId + "는 회원가입이 완료되지 않았습니다. 회원가입 후 운영진으로 지정할 수 있습니다.");
            }

            // 운영진으로 지정 (Role.MANAGER)
            user.joinCrew(crew, Role.MANAGER);
            managers.add(user);

            log.info("운영진 지정 완료: crewId={}, userId={}, school={}, studentId={}, role=MANAGER",
                    crew.getId(), user.getId(), crew.getUniv(), studentId);
        }

        return managers;
    }

    /**
     * 크루 프로필 이미지 수정
     * 
     * @param userId 현재 로그인한 사용자 ID
     * @param crewId 크루 ID
     * @param file   업로드할 이미지 파일 (null이면 초기화)
     */
    @Transactional
    public void updateCrewProfileImage(Long userId, Long crewId, org.springframework.web.multipart.MultipartFile file) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }
        // 크루 조회
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new EntityNotFoundException("해당 크루를 찾을 수 없습니다."));

        // 사용자 조회 및 권한 확인 (PRESIDENT or MANAGER or DEV)
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("사용자를 찾을 수 없습니다."));

        if ((!user.getCrew().equals(crew) || !user.getRole().isAtLeast(Role.MANAGER)) && !user.getRole().isDev()) {
            throw new AccessDeniedException("프로필 이미지 수정 권한이 없습니다.");
        }

        String profileImageUrl = null;

        // 파일이 있으면 업로드
        if (file != null && !file.isEmpty()) {
            String fileName = fileStorageService.storeFile(file);
            // URL 생성 (예: /uploads/fileName)
            // 실제 배포 시에는 도메인을 포함하거나 S3 URL을 사용해야 함
            // 로컬 테스트의 경우 WebMvcConfig 설정에 따라 접근 가능
            profileImageUrl = "/uploads/" + fileName;
        }

        // 이미지 URL 업데이트 (null이면 삭제/초기화됨)
        crew.updateProfileImage(profileImageUrl);

        log.info("크루 프로필 이미지 수정 완료: crewId={}, updatedBy={}, url={}", crewId, userId, profileImageUrl);
    }

    /**
     * 월별 크루 달력 조회
     * 
     * @param userId 현재 로그인한 사용자 ID
     * @param crewId 크루 ID
     * @param date   조회할 월의 아무 날짜 (예: 2023-10-15)
     * @return 크루 달력 응답 리스트
     */
    @Transactional(readOnly = true)
    public CrewCalendarWrapperResponse getCrewCalendar(Long userId, Long crewId, LocalDate date,
            boolean showMySchedule) {
        // 크루 및 사용자 확인
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("해당 크루를 찾을 수 없습니다."));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));

        // DEV는 모든 크루 달력 조회 가능 (crew 소속 여부 무관)
        if ((user.getCrew() == null || !user.getCrew().equals(crew)) && !user.getRole().isDev()) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 조회 기간 설정 (해당 월의 1일 ~ 마지막 날)
        LocalDate startDate = date.withDayOfMonth(1);
        LocalDate endDate = date.withDayOfMonth(date.lengthOfMonth());

        // 1. 일별 예약 수 집계 (DB에서 Count만 조회)
        List<DailyReservationCount> dailyCounts = reservationRepository.findDailyCountsByCrewAndDateBetween(
                crew, startDate, endDate);

        // 날짜별 Count 매핑
        java.util.Map<LocalDate, Long> countMap = dailyCounts.stream()
                .collect(Collectors.toMap(DailyReservationCount::getDate, DailyReservationCount::getCount));

        List<CrewCalendarResponse> calendarResponses = new java.util.ArrayList<>();

        // 2. 1일부터 말일까지 응답 생성
        for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
            Long countLong = countMap.getOrDefault(d, 0L);
            int count = countLong.intValue();

            // 혼잡도 상태 결정
            String occupancyStatus;
            if (count < 5) {
                occupancyStatus = "LOW";
            } else if (count < 10) {
                occupancyStatus = "MEDIUM";
            } else {
                occupancyStatus = "HIGH";
            }

            calendarResponses.add(CrewCalendarResponse.builder()
                    .date(d)
                    .occupancyStatus(occupancyStatus)
                    .build());
        }

        // 3. 내 예약 정보 조회 (옵션)
        List<CrewMyMonthlyReservationResponse> myReservations = null;
        if (showMySchedule) {
            myReservations = getMyMonthlyReservations(userId, crewId, startDate, endDate);
        }

        return CrewCalendarWrapperResponse.builder()
                .calendar(calendarResponses)
                .myReservations(myReservations)
                .build();
    }

    /**
     * 주간 간략 크루 달력 조회
     * 
     * @param userId 현재 로그인한 사용자 ID
     * @param crewId 크루 ID
     * @param date   조회할 날짜 (해당 주 포함)
     * @return 주간 달력 리스트
     */
    @Transactional(readOnly = true)
    public List<CrewCalendarResponse> getCrewBriefCalendar(Long userId, Long crewId, LocalDate date) {
        // 크루 및 사용자 확인
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("해당 크루를 찾을 수 없습니다."));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));

        // DEV는 모든 크루 주간 달력 조회 가능 (crew 소속 여부 무관)
        boolean isDev = user.getRole() == Role.DEV;
        if (!isDev && (user.getCrew() == null || !user.getCrew().equals(crew))) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 해당 주의 월요일 ~ 일요일 계산
        LocalDate startDate = date
                .with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        LocalDate endDate = date.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));

        // 1. 일별 예약 수 집계 (DB에서 Count만 조회)
        List<DailyReservationCount> dailyCounts = reservationRepository.findDailyCountsByCrewAndDateBetween(
                crew, startDate, endDate);

        // 날짜별 Count 매핑
        java.util.Map<LocalDate, Long> countMap = dailyCounts.stream()
                .collect(Collectors.toMap(DailyReservationCount::getDate, DailyReservationCount::getCount));

        List<CrewCalendarResponse> calendarResponses = new java.util.ArrayList<>();

        // 2. 시작일부터 종료일까지 응답 생성
        for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
            Long countLong = countMap.getOrDefault(d, 0L);
            int count = countLong.intValue();

            // 혼잡도 상태 결정
            String occupancyStatus;
            if (count < 5) {
                occupancyStatus = "LOW";
            } else if (count < 10) {
                occupancyStatus = "MEDIUM";
            } else {
                occupancyStatus = "HIGH";
            }

            calendarResponses.add(CrewCalendarResponse.builder()
                    .date(d)
                    .occupancyStatus(occupancyStatus)
                    .build());
        }

        return calendarResponses;
    }

    /**
     * 나의 달력 조회 (내 예약 + 이용 횟수 + 혼잡도)
     */
    @Transactional(readOnly = true)
    public com.boardbuddies.boardbuddiesserver.dto.crew.MyCalendarResponse getMyCalendar(Long userId, Long crewId,
            LocalDate date) {
        // 크루 및 사용자 확인
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("해당 크루를 찾을 수 없습니다."));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));

        // DEV는 모든 크루 달력 조회 가능 (crew 소속 여부 무관)
        if ((user.getCrew() == null || !user.getCrew().equals(crew)) && !user.getRole().isDev()) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 조회 기간 설정
        LocalDate startDate = date.withDayOfMonth(1);
        LocalDate endDate = date.withDayOfMonth(date.lengthOfMonth());

        // 1. 내 예약 목록 조회 (대기번호 포함)
        List<CrewMyMonthlyReservationResponse> myReservations = getMyMonthlyReservations(userId, crewId, startDate,
                endDate);

        // 2. 이용 횟수 (확정된 일반 예약 수만, 게스트 예약 제외)
        int usageCount = reservationRepository.countByUserAndCrewAndStatusAndGuestIsNull(user, crew, "confirmed").intValue();

        return com.boardbuddies.boardbuddiesserver.dto.crew.MyCalendarResponse.builder()
                .myReservations(myReservations)
                .usageCount(usageCount)
                .build();
    }

    /**
     * 내 월별 예약 내역 조회
     * 
     * @param userId    사용자 ID
     * @param crewId    크루 ID
     * @param startDate 조회 시작 날짜
     * @param endDate   조회 종료 날짜
     * @return 내 예약 목록 (날짜, 상태)
     */
    @Transactional(readOnly = true)
    public List<CrewMyMonthlyReservationResponse> getMyMonthlyReservations(Long userId, Long crewId,
            LocalDate startDate,
            LocalDate endDate) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("해당 크루를 찾을 수 없습니다."));

        // 일반 예약만 조회 (게스트 예약 제외)
        List<Reservation> reservations = reservationRepository.findAllByCrewAndUserAndDateBetweenAndGuestIsNull(
                crew, user, startDate, endDate);

        return reservations.stream()
                .map(r -> {
                    Integer waitingOrder = null;
                    if ("waiting".equals(r.getStatus())) {
                        // 대기 번호 계산 (나보다 먼저 대기한 사람 수 + 1)
                        long count = reservationRepository.countByCrewAndDateAndStatusAndCreatedAtBefore(
                                crew, r.getDate(), "waiting", r.getCreatedAt());
                        waitingOrder = (int) count + 1;
                    }
                    return CrewMyMonthlyReservationResponse.builder()
                            .reservationId(r.getId())
                            .date(r.getDate())
                            .status(r.getStatus())
                            .waitingOrder(waitingOrder)
                            .teaching(r.getTeaching())
                            .build();
                })
                .collect(Collectors.toList());
    }
}
