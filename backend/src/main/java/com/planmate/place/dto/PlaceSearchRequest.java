package com.planmate.place.dto;

import java.math.BigDecimal;

/**
 * 장소 키워드 검색 조건 (PLC-01-01). 검증은 PlaceSearchService가 한다(검색어는 앞뒤 공백을 뺀 뒤 1~50자).
 *
 * @param tripId 여행 ID (여행 도시의 지도 제공자·중심 좌표를 쓴다)
 * @param q      검색어
 * @param cursor 다음 페이지 위치. 처음엔 비우고, 앞 응답의 nextCursor를 그대로 보낸다
 * @param lat    '이 지역에서 다시 검색'의 지도 중심 위도 (선택, lng와 함께)
 * @param lng    '이 지역에서 다시 검색'의 지도 중심 경도 (선택, lat와 함께)
 */
public record PlaceSearchRequest(Long tripId, String q, String cursor, BigDecimal lat, BigDecimal lng) {
}
