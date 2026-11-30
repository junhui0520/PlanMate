package com.planmate.trip.dto;

import com.planmate.participant.entity.TripMember;

import java.time.LocalDate;

/**
 * TRP-02-01 내 여행 카드 한 장 (contracts/trip.yaml TripListResponse).
 * 화면: 첫 줄 제목 + "4명", 아래 줄 도시 · 기간 · 내 역할 배지 · "여행 중" 배지
 */
public record TripListResponse(
        Long tripId,
        String title,
        String cityName, // 도시명 한글 (CITY.NAME_KO)
        LocalDate startDate,
        LocalDate endDate,
        Integer peopleCount,
        TripMember.Role myRole, // OWNER = 소유자, EDITOR = 편집, VIEWER = 조회
        boolean traveling) { // 시작일 <= 여행 도시 현지 오늘 <= 종료일
}