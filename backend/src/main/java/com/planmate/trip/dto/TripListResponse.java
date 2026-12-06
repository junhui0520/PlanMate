package com.planmate.trip.dto;

import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.participant.entity.TripMember;

import java.time.LocalDate;

/**
 * TRP-02-01 내 여행 카드 한 장 (contracts/trip.yaml TripListResponse).
 * 화면(디자인2 B-01): 영문 도시명 크게 + 도시 · 나라, 오른쪽 D-n 또는 "여행 중" + 현지 시간 UTC,
 * 제목, 기간, 아래 줄 "4명" ........ 공개 상태(소유자만) · 내 역할
 */
public record TripListResponse(
        Long tripId,
        String title,
        String cityName, // 도시명 한글 (CITY.NAME_KO)
        LocalDate startDate,
        LocalDate endDate,
        Integer peopleCount,
        TripMember.Role myRole, // OWNER = 소유자, EDITOR = 편집, VIEWER = 조회
        boolean traveling, // 시작일 <= 여행 도시 현지 오늘 <= 종료일
        // PUB-02-03 커뮤니티 공개 상태 (D PublicPostService.findShareStatus). 소유자 카드에만, 아니면 null.
        // 화면 글자: PUBLIC = "공개", 나머지(NONE·PRIVATE·ADMIN_HIDDEN) = "비공개"
        PostShareStatusResponse.Status shareStatus,
        Long publicPostId, // 공개 중이면 게시물 ID ("공개"를 누르면 공개 상세로), 아니면 null
        // 디자인2 B-01 카드 I안: 도시 이름 크게("TOKYO / 도쿄 · 일본") + D-n·현지 시간
        String cityNameEn, // 도시명 영문 (CITY.NAME_EN). 화면은 대문자로 크게
        String countryCode, // 나라 코드 (CITY.COUNTRY_CODE, 예: JP). 화면이 나라 이름으로 바꿈
        String timezone, // 여행 도시 IANA 시간대 (CITY.TIMEZONE). 화면이 현지 오늘로 D-n 계산
        String utcOffset) { // 지금 시각 기준 UTC와의 차이 (예: +09:00). "현지 시간 UTC+9"
}