package com.planmate.trip.dto;

/**
 * TRP-01-02 도시 검색 결과 한 줄 (contracts/trip.yaml CitySearchResponse). 화면 표시 "도쿄 · 일본".
 *
 * @param cityId      도시 ID. 고르면 GET /api/cities/{cityId}로 시간대·지도 정보를 받는다
 * @param cityName    보여 줄 이름. 검색어가 다른 한국어 이름에 맞았으면 괄호로 같이 (예: "냐짱(나트랑)")
 * @param countryName 국가 이름 (한국어, 없으면 영어)
 */
public record CitySearchResponse(Long cityId, String cityName, String countryName) {
}
