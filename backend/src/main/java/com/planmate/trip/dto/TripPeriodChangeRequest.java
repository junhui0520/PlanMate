package com.planmate.trip.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * TRP-03-03 기간 변경 입력 (contracts/trip.yaml TripPeriodChangeRequest).
 * 날짜끼리 비교·시작일 범위는 TripPeriodService에서 검사한다(여행지 시간대가 필요).
 */
public record TripPeriodChangeRequest(
        // 현지 날짜, 시간대 변환 없음
        @NotNull(message = "입력값을 확인해 주세요.")
        LocalDate startDate,

        @NotNull(message = "입력값을 확인해 주세요.")
        LocalDate endDate
) {
}
