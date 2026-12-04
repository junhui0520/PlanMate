package com.planmate.participant.dto;

/**
 * 초대받은 여행 정보 (COL-02-01 참여 확인 화면, A-P14).
 * - 로그인 전: 여행 제목만. 나머지는 null, joined=false
 * - 로그인 후: 여행 제목·도시·소유자 닉네임·참여 역할(VIEWER). 이미 참여 중이면 joined=true + tripId(화면이 여행으로 이동)
 * 일정·참여자·위치는 주지 않는다.
 */
public record InviteInfoResponse(String tripTitle, String cityName, String ownerNickname, String role,
                                 boolean joined, Long tripId) {

    /** 로그인 전: 제목만 */
    public static InviteInfoResponse guest(String tripTitle) {
        return new InviteInfoResponse(tripTitle, null, null, null, false, null);
    }
}
