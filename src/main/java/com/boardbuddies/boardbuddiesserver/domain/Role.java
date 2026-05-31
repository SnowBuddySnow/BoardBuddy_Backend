package com.boardbuddies.boardbuddiesserver.domain;

/**
 * 동아리 내 역할
 */
public enum Role {
    TEMP(0),       // 임시 사용자 (로그인 후 동아리 미가입)
    MEMBER(1),     // 일반 회원
    MANAGER(2),    // 운영진
    PRESIDENT(3),  // 회장
    DEV(4);        // 개발자 (최고 관리자, 모든 동아리 접근 가능)

    private final int level;

    Role(int level) {
        this.level = level;
    }

    /**
     * 권한 레벨 반환
     * @return 권한 레벨 (0: TEMP, 1: MEMBER, 2: MANAGER, 3: PRESIDENT, 4: DEV)
     */
    public int getLevel() {
        return level;
    }

    /**
     * 현재 권한이 지정된 권한 이상인지 확인
     * @param requiredRole 최소 필요한 권한
     * @return true면 권한 충족
     */
    public boolean isAtLeast(Role requiredRole) {
        return this.level >= requiredRole.level;
    }

    /**
     * DEV 권한인지 확인
     * @return true면 DEV 권한
     */
    public boolean isDev() {
        return this == DEV;
    }
}

