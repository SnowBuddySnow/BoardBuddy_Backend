package com.boardbuddies.boardbuddiesserver.service;

import com.boardbuddies.boardbuddiesserver.domain.*;
import com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMultiResponse;
import com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationRequest;
import com.boardbuddies.boardbuddiesserver.exception.DuplicateReservationException;
import com.boardbuddies.boardbuddiesserver.repository.CrewRepository;
import com.boardbuddies.boardbuddiesserver.repository.GuestRepository;
import com.boardbuddies.boardbuddiesserver.repository.ReservationRepository;
import com.boardbuddies.boardbuddiesserver.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationService {

    private final CrewRepository crewRepository;
    private final UserRepository userRepository;
    private final GuestRepository guestRepository;
    private final ReservationRepository reservationRepository;
    private final RedissonClient redissonClient;
    private final TransactionTemplate transactionTemplate;

    /**
     * 시즌방 예약 (일괄 신청)
     */
    public ReservationMultiResponse reserve(Long userId, Long crewId, ReservationRequest request) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }
        // 1. 크루 조회 (DB 락 제거 -> 일반 조회)
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        // 2. 사용자 조회 및 권한 검증
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));

        if (!user.getCrew().equals(crew)) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }
        if (user.getRole() == Role.TEMP || !user.getIsRegistered()) {
            throw new RuntimeException("승인된 회원만 예약할 수 있습니다.");
        }

        // 2-1. 게스트 예약인 경우 게스트 조회 및 검증
        Guest guest = null;
        if (request.getGuestId() != null) {
            guest = guestRepository.findById(request.getGuestId())
                    .orElseThrow(() -> new RuntimeException("게스트를 찾을 수 없습니다."));
        }

        // 3. 오픈 시각 검증
        validateOpenTime(crew, request.getDates());

        List<ReservationMultiResponse.ReservationResult> results = new ArrayList<>();
        int succeeded = 0;
        int failed = 0;

        // 4. 날짜별 처리
        for (LocalDate date : request.getDates()) {
            try {
                // 개별 날짜 검증 및 예약 (분산 락 적용)
                Reservation reservation = processSingleReservationWithLock(user, crew, date, guest);

                String status = "created";
                if ("waiting".equals(reservation.getStatus())) {
                    status = "waiting";
                }

                results.add(ReservationMultiResponse.ReservationResult.builder()
                        .date(date)
                        .status(status)
                        .reservationId(reservation.getId())
                        .build());
                succeeded++;
            } catch (DuplicateReservationException e) {
                // 중복 예약 예외 명시적 처리
                results.add(ReservationMultiResponse.ReservationResult.builder()
                        .date(date)
                        .status("duplicated")
                        .build());
                failed++;
            } catch (Exception e) {
                String status = "invalid";
                String reason = e.getMessage();

                if (reason != null && reason.contains("잔여 수량"))
                    status = "sold_out";
                else if (reason != null && (reason.contains("오픈 전") || reason.contains("마감")))
                    status = "closed";
                else if (reason != null && reason.contains("이미 예약"))
                    status = "duplicated";

                // 락 획득 실패 시 (너무 많은 요청 몰림)
                else if (reason != null && reason.contains("잠시 후"))
                    status = "retry_lazily";

                results.add(ReservationMultiResponse.ReservationResult.builder()
                        .date(date)
                        .status(status)
                        .build());
                failed++;
            }
        }

        // 5. 응답 생성
        return ReservationMultiResponse.builder()
                .crewId(crew.getId())
                .results(results)
                .summary(ReservationMultiResponse.ReservationSummary.builder()
                        .requested(request.getDates().size())
                        .succeeded(succeeded)
                        .failed(failed)
                        .build())
                .build();
    }

    private Reservation processSingleReservationWithLock(User user, Crew crew, LocalDate date, Guest guest) {
        String lockKey = "lock:reservation:" + crew.getId() + ":" + date;
        // 락 획득 시도
        RLock lock = redissonClient.getLock(lockKey);

        try {
            // waitTime: 락 획득 대기 시간 (5초), leaseTime: 락 보유 시간 (3초 - 자동 해제)
            boolean available = lock.tryLock(5, 3, java.util.concurrent.TimeUnit.SECONDS);
            if (!available) {
                throw new RuntimeException("접속량이 많아 처리가 지연되고 있습니다. 잠시 후 다시 시도해주세요.");
            }

            // 트랜잭션 템플릿을 사용하여 트랜잭션 보장
            return transactionTemplate.execute(status -> processSingleReservationLogic(user, crew, date, guest));

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // 인터럽트 상태 복구
            throw new RuntimeException("서버 오류가 발생했습니다.");
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    protected Reservation processSingleReservationLogic(User user, Crew crew, LocalDate date, Guest guest) {
        // 1. 과거 날짜 제외
        if (date.isBefore(LocalDate.now())) {
            throw new RuntimeException("과거 날짜는 예약할 수 없습니다.");
        }

        // 2. 중복 체크 (게스트 예약인 경우 게스트 기준, 일반 예약인 경우 사용자 기준)
        // 성능 최적화: EXISTS 쿼리 사용 (전체 엔티티 조회 대신 존재 여부만 확인)
        if (guest != null) {
            // 게스트 예약 중복 체크: 같은 게스트가 같은 크루의 같은 날짜에 이미 예약했는지 확인
            if (reservationRepository.existsByGuestAndCrewAndDate(guest, crew, date)) {
                throw new DuplicateReservationException("이미 해당 날짜에 게스트 예약이 존재합니다. 예약 신청에 실패했습니다.");
            }
        } else {
            // 일반 예약 중복 체크: 같은 사용자가 같은 크루의 같은 날짜에 일반 예약(게스트 예약 제외)이 이미 있는지 확인
            // 게스트 예약은 제외하므로, 동일 날짜에 게스트 예약 후 본인 예약도 가능
            if (reservationRepository.existsByUserAndCrewAndDateAndGuestIsNull(user, crew, date)) {
                throw new DuplicateReservationException("이미 해당 날짜에 예약이 존재합니다. 예약 신청에 실패했습니다.");
            }
        }

        // 3. 용량(Capacity) 체크 - 제한 설정된 경우에만
        Long currentCount = reservationRepository.countByCrewAndDate(crew, date);
        String status = "confirmed";

        if (crew.getIsCapacityLimited() && currentCount >= crew.getDailyCapacity()) {
            status = "waiting";
        }

        // 4. 예약 생성
        Reservation reservation = Reservation.builder()
                .user(user)
                .crew(crew)
                .guest(guest)
                .date(date)
                .status(status)
                .build();

        reservationRepository.save(reservation);
        return reservation;
    }

    /**
     * 예약 취소 (일괄 취소)
     */
    @Transactional
    public void cancel(Long userId, Long crewId, ReservationRequest request) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }
        // 1. 크루 조회 (비관적 락 사용 - 동시성 제어)
        Crew crew = crewRepository.findByIdWithLock(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        // 2. 사용자 조회
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));

        // 2-1. 게스트 예약 취소인 경우 게스트 조회
        Guest guest = null;
        if (request.getGuestId() != null) {
            guest = guestRepository.findById(request.getGuestId())
                    .orElseThrow(() -> new RuntimeException("게스트를 찾을 수 없습니다."));
        }

        // 2-2. 관리자가 타인의 예약을 삭제하는 경우 대상 사용자 조회
        User targetUser = null;
        if (request.getTargetUserId() != null) {
            // targetUserId가 지정된 경우, 관리자 권한 확인
            boolean isAdmin = user.getCrew() != null && user.getCrew().equals(crew)
                    && user.getRole().isAtLeast(Role.MANAGER);
            boolean isDev = user.getRole().isDev();

            if (!isAdmin && !isDev) {
                throw new RuntimeException("타인의 예약을 삭제할 권한이 없습니다. 크루 운영진만 가능합니다.");
            }

            targetUser = userRepository.findById(request.getTargetUserId())
                    .orElseThrow(() -> new RuntimeException("대상 사용자를 찾을 수 없습니다."));
        }

        // 3. 날짜별 취소 처리
        for (LocalDate date : request.getDates()) {
            cancelSingleReservation(user, crew, date, guest, targetUser);
        }
    }

    private void cancelSingleReservation(User user, Crew crew, LocalDate date, Guest guest, User targetUser) {
        // 예약 조회
        Reservation targetReservation;

        if (guest != null) {
            // 게스트 예약 취소: guestId가 필수로 있어야 함
            targetReservation = reservationRepository.findByGuestAndCrewAndDate(guest, crew, date)
                    .orElseThrow(() -> new RuntimeException("해당 날짜에 게스트 예약이 없습니다."));

            // 게스트 예약 권한 확인: 예약을 등록한 사용자 본인이거나, 크루 운영진(MANAGER 이상)이어야 함
            boolean isOwner = targetReservation.getUser().getId().equals(user.getId());
            boolean isAdmin = user.getCrew() != null && user.getCrew().equals(crew)
                    && user.getRole().isAtLeast(Role.MANAGER);
            boolean isDev = user.getRole().isDev();

            if (!isOwner && !isAdmin && !isDev) {
                throw new RuntimeException("예약 삭제 권한이 없습니다. 본인이 등록한 게스트 예약이거나 크루 운영진만 삭제할 수 있습니다.");
            }
        } else {
            // 일반 예약 취소
            // targetUser가 지정된 경우 (관리자가 타인의 예약 삭제)
            User reservationOwner = (targetUser != null) ? targetUser : user;

            targetReservation = reservationRepository.findByUserAndCrewAndDateAndGuestIsNull(
                    reservationOwner, crew, date)
                    .orElseThrow(() -> new RuntimeException("해당 날짜에 일반 예약이 없습니다. 게스트 예약을 취소하려면 guest_id를 포함해주세요."));

            // 권한 확인: 본인의 예약이거나, 크루 운영진(MANAGER 이상)이어야 함
            boolean isOwner = targetReservation.getUser().getId().equals(user.getId());
            boolean isAdmin = user.getCrew() != null && user.getCrew().equals(crew)
                    && user.getRole().isAtLeast(Role.MANAGER);
            boolean isDev = user.getRole().isDev();

            if (!isOwner && !isAdmin && !isDev) {
                throw new RuntimeException("예약 삭제 권한이 없습니다. 본인의 예약이거나 크루 운영진만 삭제할 수 있습니다.");
            }
        }

        String oldStatus = targetReservation.getStatus();

        // 예약 삭제
        reservationRepository.delete(targetReservation);

        // 만약 기존 상태가 CONFIRMED였다면, 대기열 승격 시도
        if ("confirmed".equals(oldStatus)) {
            promoteNextWaitingUser(crew, date);
        }
    }

    /**
     * 예약 삭제 (단건 - reservation_id 기반)
     * 
     * @param userId        현재 로그인한 사용자 ID
     * @param crewId        크루 ID
     * @param reservationId 삭제할 예약 ID
     */
    @Transactional
    public void deleteReservation(Long userId, Long crewId, Long reservationId) {
        if (userId == null || crewId == null || reservationId == null) {
            throw new IllegalArgumentException("User ID, Crew ID, and Reservation ID must not be null");
        }

        // 1. 사용자 조회
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));

        // 2. 크루 조회
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        // 3. 예약 조회
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new RuntimeException("예약을 찾을 수 없습니다."));

        // 4. 예약이 해당 크루의 예약인지 확인
        if (!reservation.getCrew().getId().equals(crewId)) {
            throw new RuntimeException("해당 크루의 예약이 아닙니다.");
        }

        // 5. 권한 확인: 본인의 예약이거나, 크루 운영진(MANAGER 이상)이어야 함
        boolean isOwner = reservation.getUser().getId().equals(userId);
        boolean isAdmin = user.getCrew() != null && user.getCrew().equals(crew)
                && user.getRole().isAtLeast(Role.MANAGER);
        boolean isDev = user.getRole().isDev();

        if (!isOwner && !isAdmin && !isDev) {
            throw new RuntimeException("예약 삭제 권한이 없습니다. 본인의 예약이거나 크루 운영진만 삭제할 수 있습니다.");
        }

        String oldStatus = reservation.getStatus();

        // 6. 예약 삭제
        reservationRepository.delete(reservation);

        // 7. 만약 기존 상태가 CONFIRMED였다면, 대기열 승격 시도
        if ("confirmed".equals(oldStatus)) {
            promoteNextWaitingUser(crew, reservation.getDate());
        }
    }

    /**
     * 예약 상세 조회 (reservation_id 기반)
     * 
     * @param userId        현재 로그인한 사용자 ID
     * @param crewId        크루 ID
     * @param reservationId 예약 ID
     * @return 예약 상세 정보
     */
    @Transactional(readOnly = true)
    public com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDetailResponse getReservationDetail(
            Long userId, Long crewId, Long reservationId) {
        if (userId == null || crewId == null || reservationId == null) {
            throw new IllegalArgumentException("User ID, Crew ID, and Reservation ID must not be null");
        }

        // 1. 사용자 조회
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));

        // 2. 크루 조회
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        // 3. 권한 확인 (크루 멤버만 조회 가능, DEV는 모든 크루 조회 가능)
        if ((user.getCrew() == null || !user.getCrew().equals(crew)) && !user.getRole().isDev()) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 4. 예약 조회 (User, Guest Fetch Join)
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new RuntimeException("예약을 찾을 수 없습니다."));

        // 5. 예약이 해당 크루의 예약인지 확인
        if (!reservation.getCrew().getId().equals(crewId)) {
            throw new RuntimeException("해당 크루의 예약이 아닙니다.");
        }

        // 6. 대기 순번 계산 (waiting 상태인 경우)
        Integer waitingPosition = null;
        if ("waiting".equals(reservation.getStatus())) {
            List<Reservation> waitingList = reservationRepository
                    .findByCrewAndDateAndStatusOrderByCreatedAtAsc(crew, reservation.getDate(), "waiting");

            for (int i = 0; i < waitingList.size(); i++) {
                if (waitingList.get(i).getId().equals(reservationId)) {
                    waitingPosition = i + 1; // 1부터 시작
                    break;
                }
            }
        }

        // 7. 권한 기반 액션 가능 여부 계산
        boolean isOwner = reservation.getUser().getId().equals(userId);
        boolean isAdmin = user.getRole().isAtLeast(Role.MANAGER);
        boolean isDev = user.getRole().isDev();

        boolean canDelete = isOwner || isAdmin || isDev;
        boolean canApplyTeaching = "confirmed".equals(reservation.getStatus())
                && !reservation.getTeaching()
                && isOwner
                && reservation.getGuest() == null; // 게스트 예약은 강습 신청 불가

        // 8. 응답 DTO 생성
        com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDetailResponse.ReservationDetailResponseBuilder builder = com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDetailResponse
                .builder()
                .reservationId(reservation.getId())
                .crewId(crew.getId())
                .crewName(crew.getName())
                .date(reservation.getDate())
                .status(reservation.getStatus())
                .createdAt(reservation.getCreatedAt())
                .teaching(reservation.getTeaching())
                .userId(reservation.getUser().getId())
                .userName(reservation.getUser().getName())
                .userRole(reservation.getUser().getRole() != null ? reservation.getUser().getRole().name() : null)
                .canApplyTeaching(canApplyTeaching)
                .canDelete(canDelete)
                .waitingPosition(waitingPosition);

        // 9. 게스트 정보 추가 (게스트 예약인 경우)
        if (reservation.getGuest() != null) {
            builder.isGuestReservation(true)
                    .guestId(reservation.getGuest().getId())
                    .guestName(reservation.getGuest().getName());
        } else {
            builder.isGuestReservation(false);
        }

        return builder.build();
    }

    private void promoteNextWaitingUser(Crew crew, LocalDate date) {
        // 대기열에서 가장 오래된 예약 조회
        List<Reservation> waitingList = reservationRepository.findByCrewAndDateAndStatusOrderByCreatedAtAsc(
                crew, date, "waiting");

        if (!waitingList.isEmpty()) {
            Reservation nextReservation = waitingList.get(0);
            nextReservation.confirm();
            log.info("대기열 승격: reservationId={}, userId={}", nextReservation.getId(), nextReservation.getUser().getId());
        }
    }

    /**
     * 크루 수용 인원 증가 시 대기열 승격 처리
     */
    @Transactional
    public void promoteWaitingUsers(Crew crew) {
        // 대기 중인 모든 예약 조회
        List<Reservation> waitingReservations = reservationRepository.findByCrewAndStatus(crew, "waiting");

        // 날짜별로 그룹화
        List<LocalDate> dates = waitingReservations.stream()
                .map(Reservation::getDate)
                .distinct()
                .toList();

        for (LocalDate date : dates) {
            // 해당 날짜의 현재 확정된 예약 수 조회
            long confirmedCount = reservationRepository.findByCrewAndDate(crew, date).stream()
                    .filter(r -> "confirmed".equals(r.getStatus()))
                    .count();

            // 남은 자리 계산
            long remaining = crew.getDailyCapacity() - confirmedCount;

            if (remaining > 0) {
                // 대기열에서 오래된 순으로 조회
                List<Reservation> waitingList = reservationRepository.findByCrewAndDateAndStatusOrderByCreatedAtAsc(
                        crew, date, "waiting");

                // 남은 자리만큼 승격
                for (int i = 0; i < Math.min(remaining, waitingList.size()); i++) {
                    Reservation reservation = waitingList.get(i);
                    reservation.confirm();
                    log.info("대기열 승격 (용량 증가): reservationId={}, userId={}", reservation.getId(),
                            reservation.getUser().getId());
                }
            }
        }
    }

    /**
     * 날짜별 예약 상세 조회 (단건)
     */
    @Transactional(readOnly = true)
    public com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDayDetailResponse getDayReservationDetail(
            Long userId, Long crewId, LocalDate date) {
        if (userId == null || crewId == null) {
            throw new IllegalArgumentException("User ID and Crew ID must not be null");
        }

        // 1. 사용자 및 크루 조회
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        // DEV는 모든 크루 예약 조회 가능 (crew 소속 여부 무관)
        if ((user.getCrew() == null || !user.getCrew().equals(crew)) && !user.getRole().isDev()) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 2. 상태 결정 (open/closed)
        String status = "open";
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));

        // 2-1. 마감 시간 체크 (예약일 다음날 새벽 2시까지)
        LocalDateTime deadline = getDeadline(date);
        if (now.isAfter(deadline)) {
            status = "closed";
        }

        // 2-2. 오픈 시간 체크
        if (crew.getReservationDay() != null && crew.getReservationTime() != null) {
            LocalDateTime openDateTime = getOpenDateTime(date, crew);
            if (now.isBefore(openDateTime)) {
                status = "closed";
            }
        }

        // Fetch Join으로 N+1 문제 방지
        List<Reservation> reservations = reservationRepository.findAllByCrewAndDateOrderByCreatedAtAscWithFetch(crew,
                date);

        int booked = 0;
        List<com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMemberResponse> memberList = new ArrayList<>();
        List<com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMemberResponse> waitingMemberList = new ArrayList<>();
        com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDayDetailResponse.MyReservationInfo myReservationInfo = null;

        for (Reservation r : reservations) {
            com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMemberResponse.ReservationMemberResponseBuilder memberResponseBuilder = com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMemberResponse
                    .builder()
                    .reservationId(r.getId())
                    .userId(r.getUser().getId())
                    .profileImageUrl(r.getUser().getProfileImageUrl());

            // 게스트 예약인 경우 게스트 이름을 name에 표시, 예약한 부원 이름은 registeredByName에 표시, role은 'VISITOR'
            if (r.getGuest() != null) {
                memberResponseBuilder.name(r.getGuest().getName()) // 게스트 이름
                        .guestId(r.getGuest().getId())
                        .registeredByName(r.getUser().getName()) // 예약한 부원 이름
                        .role("VISITOR") // 게스트 예약인 경우 role은 'VISITOR'
                        .teaching(r.getTeaching());
            } else {
                memberResponseBuilder.name(r.getUser().getName()) // 일반 예약은 부원 이름
                        .role(r.getUser().getRole() != null ? r.getUser().getRole().name() : null) // 일반 예약은 부원의 role
                        .teaching(r.getTeaching());
            }

            com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMemberResponse memberResponse = memberResponseBuilder
                    .build();

            if ("confirmed".equals(r.getStatus())) {
                booked++;
                memberList.add(memberResponse);
            } else if ("waiting".equals(r.getStatus())) {
                waitingMemberList.add(memberResponse);
            }

            // 내 예약 확인 (일반 예약 또는 본인이 예약한 게스트 예약)
            if (r.getUser().getId().equals(userId)) {
                myReservationInfo = com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDayDetailResponse.MyReservationInfo
                        .builder()
                        .reservationId(r.getId())
                        .teaching(r.getTeaching())
                        .build();
            }
        }

        return com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDayDetailResponse.builder().date(date)
                .status(status).booked(booked).waitingCount(waitingMemberList.size()).capacity(crew.getDailyCapacity())
                .memberList(memberList).waitingMemberList(waitingMemberList).myReservation(myReservationInfo).build();
    }

    /**
     * 예약 마감 시간 계산
     * 해당 날짜의 다음날 새벽 2시
     */
    private LocalDateTime getDeadline(LocalDate date) {
        return date.plusDays(1).atTime(2, 0);
    }

    /**
     * 예약 오픈 시간 계산
     * 매주 {reservation_day}의 {reservation_offset}일 전에 {reservation_day}부터 7일 간의 예약이
     * 열림
     */
    private LocalDateTime getOpenDateTime(LocalDate targetDate, Crew crew) {
        java.time.DayOfWeek javaDayOfWeek = convertDomainDayToJavaDay(crew.getReservationDay());

        // 타겟 날짜가 속한 주(=예약 배차)의 시작일 구하기
        // targetDate보다 같거나 이전의 가장 가까운 reservationDay가 해당 배차의 시작일
        LocalDate batchStartDate = targetDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(javaDayOfWeek));

        // 오픈일: 배차 시작일 - offset
        int offset = crew.getReservationOffset() != null ? crew.getReservationOffset() : 0;
        LocalDate openDate = batchStartDate.minusDays(offset);

        return LocalDateTime.of(openDate, crew.getReservationTime());
    }

    private java.time.DayOfWeek convertDomainDayToJavaDay(DayOfWeek domainDay) {
        switch (domainDay) {
            case MONDAY:
                return java.time.DayOfWeek.MONDAY;
            case TUESDAY:
                return java.time.DayOfWeek.TUESDAY;
            case WEDNESDAY:
                return java.time.DayOfWeek.WEDNESDAY;
            case THURSDAY:
                return java.time.DayOfWeek.THURSDAY;
            case FRIDAY:
                return java.time.DayOfWeek.FRIDAY;
            case SATURDAY:
                return java.time.DayOfWeek.SATURDAY;
            case SUNDAY:
                return java.time.DayOfWeek.SUNDAY;
            default:
                throw new IllegalArgumentException("Invalid DayOfWeek: " + domainDay);
        }
    }

    private void validateOpenTime(Crew crew, List<LocalDate> dates) {
        if (crew.getReservationDay() == null || crew.getReservationTime() == null) {
            return;
        }

        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

        for (LocalDate date : dates) {
            // 1. 마감 시간 체크
            // LocalDateTime deadline = getDeadline(date);
            // if (now.isAfter(deadline)) {
            // throw new RuntimeException("예약 마감 시간이 지났습니다. (" + date + ")");
            // }

            // 2. 오픈 시간 체크
            LocalDateTime openDateTime = getOpenDateTime(date, crew);
            if (now.isBefore(openDateTime)) {
                throw new RuntimeException("아직 예약 오픈 시간이 아닙니다. (" + date + " 예약은 " + openDateTime + "에 오픈)");
            }

        }
    }

    /**
     * 내 예약 내역 (이번주 + 다음주) 조회 - 메인 화면용
     */
    @Transactional(readOnly = true)
    public List<com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationCalendarResponse> getMyCalendarReservations(
            Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("User ID must not be null");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다."));

        // 이번 주 월요일 ~ 다음 주 일요일
        LocalDate now = LocalDate.now(ZoneId.of("Asia/Seoul"));
        LocalDate start = now.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        LocalDate end = start.plusWeeks(2).minusDays(1);

        // 일반 예약만 조회 (게스트 예약 제외)
        List<Reservation> reservations = reservationRepository
                .findAllByUserAndGuestIsNullAndDateBetweenOrderByCreatedAtDesc(user,
                        start, end);

        return reservations.stream()
                .map(r -> com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationCalendarResponse.builder()
                        .reservationId(r.getId())
                        .date(r.getDate())
                        .status(r.getStatus())
                        .teaching(r.getTeaching())
                        .build())
                .toList();
    }

    /**
     * 강습 신청
     * 예약이 확정된 경우에만 신청 가능
     */
    @Transactional
    public void applyTeaching(Long userId, Long crewId, Long reservationId) {
        if (userId == null || crewId == null || reservationId == null) {
            throw new IllegalArgumentException("User ID, Crew ID, and Reservation ID must not be null");
        }

        // 1. 사용자 및 크루 조회
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        if (!user.getCrew().equals(crew)) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 2. 예약 조회
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new RuntimeException("예약을 찾을 수 없습니다."));

        // 3. 예약이 해당 크루의 예약인지 확인
        if (!reservation.getCrew().getId().equals(crewId)) {
            throw new RuntimeException("해당 크루의 예약이 아닙니다.");
        }

        // 4. 권한 확인 (본인의 예약인지 확인)
        if (!reservation.getUser().getId().equals(userId)) {
            throw new RuntimeException("본인의 예약만 강습을 신청할 수 있습니다.");
        }

        // 5. 게스트 예약인 경우 제외
        if (reservation.getGuest() != null) {
            throw new RuntimeException("게스트 예약은 강습을 신청할 수 없습니다.");
        }

        // 6. 예약 상태 확인 (확정된 경우에만 강습 신청 가능)
        if (!"confirmed".equals(reservation.getStatus())) {
            throw new RuntimeException("예약이 확정된 경우에만 강습을 신청할 수 있습니다.");
        }

        // 7. 강습 신청
        reservation.applyTeaching();
    }

    /**
     * 강습 취소
     */
    @Transactional
    public void cancelTeaching(Long userId, Long crewId, Long reservationId) {
        if (userId == null || crewId == null || reservationId == null) {
            throw new IllegalArgumentException("User ID, Crew ID, and Reservation ID must not be null");
        }

        // 1. 사용자 및 크루 조회
        User user = Objects.requireNonNull(userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("사용자를 찾을 수 없습니다.")));
        Crew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new RuntimeException("크루를 찾을 수 없습니다."));

        if (!user.getCrew().equals(crew)) {
            throw new RuntimeException("해당 크루의 회원이 아닙니다.");
        }

        // 2. 예약 조회
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new RuntimeException("예약을 찾을 수 없습니다."));

        // 3. 예약이 해당 크루의 예약인지 확인
        if (!reservation.getCrew().getId().equals(crewId)) {
            throw new RuntimeException("해당 크루의 예약이 아닙니다.");
        }

        // 4. 권한 확인 (본인의 예약인지 확인)
        if (!reservation.getUser().getId().equals(userId)) {
            throw new RuntimeException("본인의 예약만 강습을 취소할 수 있습니다.");
        }

        // 5. 강습 취소
        reservation.cancelTeaching();
    }
}
