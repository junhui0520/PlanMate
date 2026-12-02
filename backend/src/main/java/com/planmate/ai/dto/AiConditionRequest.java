package com.planmate.ai.dto;

import com.planmate.place.dto.PlaceResponse;
import com.planmate.trip.entity.Trip;

import java.math.BigDecimal;

/**
 * AI 추천 조건 (AIT-01-01). 저장하지 않고 이번 추천 요청에만 쓴다. 약속은 contracts/ai.yaml.
 * 화면(features/ai/api/aiApi.ts의 AiCondition)과 같은 모양이다. 서버가 AiConditionService에서 같은 규칙으로 다시 검사한다.
 *
 * @param travelMode     기본 이동수단 (이번 추천에만 사용, 여행의 기본 이동수단은 바꾸지 않음)
 * @param density        일정 밀도
 * @param activityStart  하루 활동 시작 "HH:mm" (현지 24시간, 5분 단위)
 * @param activityEnd    하루 활동 종료 "HH:mm"
 * @param arrivalPlace   첫날 도착 장소 (선택)
 * @param arrivalTime    첫날 도착 시각 "HH:mm" (선택)
 * @param departurePlace 마지막 날 출발 장소 (선택)
 * @param departureTime  마지막 날 출발 시각 "HH:mm" (선택)
 * @param lodgingPlace   숙소 (선택, 날짜별 숙소는 후속)
 */
public record AiConditionRequest(
        Trip.TravelMode travelMode,
        Density density,
        String activityStart,
        String activityEnd,
        PlaceInput arrivalPlace,
        String arrivalTime,
        PlaceInput departurePlace,
        String departureTime,
        PlaceInput lodgingPlace) {

    /** 일정 밀도: 여유(하루 3곳) / 보통(4~5곳) / 알참(6곳 이상) */
    public enum Density { RELAXED, NORMAL, PACKED }

    /** 장소 검색(PLC-01-01)으로 고른 장소. 공통 장소 형식(PLC-01-02)에서 필요한 칸만 */
    public record PlaceInput(
            PlaceResponse.Provider provider,
            String placeId,
            String placeName,
            String address,
            BigDecimal lat,
            BigDecimal lng,
            PlaceResponse.Category category) {
    }
}
