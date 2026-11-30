package com.planmate.trip.dto;

/**
 * TRP-02-01 내 여행 목록 조건 (contracts/trip.yaml GET /api/trips 매개변수).
 * 검사(탭 값·글자 수·범위)는 TripService가 한다. 보내지 않은 값은 null.
 */
public record TripSearchRequest(
        String tab, // ALL(기본) / UPCOMING / PAST
        String q, // 검색어, 앞뒤 공백 제거 후 1~50자 (없거나 공백만이면 검색하지 않음)
        Long after, // 지금까지 받은 마지막 카드의 tripId (null = 첫 10개)
        Integer page) { // 몇 번째 요청인지(0부터), 응답에 그대로 돌려줌
}