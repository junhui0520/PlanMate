package com.planmate.place.dto;

/**
 * 카테고리별 권장 체류시간 한 줄 (PLC-02-01). 화면이 장소 상세의 "권장 체류 90분"과
 * 일정 추가 창의 기본 체류시간에 쓴다.
 *
 * @param category    공통 장소 형식의 카테고리 코드
 * @param stayMinutes 권장 체류시간(분). 숙소·교통이거나 기준 값이 없으면 null(표시 안 함)
 */
public record RecommendedStayResponse(PlaceResponse.Category category, Integer stayMinutes) {
}
