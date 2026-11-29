package com.planmate.trip.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * TRP-05-02 휴지통 목록 한 줄 (contracts/trip.yaml TrashListResponse).
 * 화면: 제목 / "도시 · 기간" / "삭제 11.03 · 영구 삭제 예정 11.10 오후 07:00" / [복원] [삭제]
 */
public record TrashListResponse(
        Long tripId,
        String title,
        String cityName, // 도시명 한글 (CITY.NAME_KO)
        LocalDate startDate,
        LocalDate endDate,
        LocalDateTime deletedAt, // 삭제 시각 (서버 시각)
        LocalDateTime purgeAt) { // 영구 삭제 예정 시각 = 삭제 시각 + 7일 (저장하지 않고 계산, 11/23 결정)
}
