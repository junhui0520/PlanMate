package com.planmate.trip.dto;

import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.participant.entity.TripMember;

import java.time.LocalDate;

/**
 * TRP-02-01 내 여행 카드 한 장 (contracts/trip.yaml TripListResponse).
 * 화면: 첫 줄 제목 + 공개 상태("공개"/"비공개", 소유자만) + "4명", 아래 줄 도시 · 기간 · 내 역할 배지 · "여행 중" 배지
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
        Long publicPostId) { // 공개 중이면 게시물 ID ("공개"를 누르면 공개 상세로), 아니면 null
}