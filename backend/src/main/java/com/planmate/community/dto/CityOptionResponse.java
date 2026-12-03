package com.planmate.community.dto;

/**
 * PUB-03-02 커뮤니티 [도시 ▼] 목록 한 줄. 지금 공개 중인 게시물의 원래 여행 도시 (B findBasicInfo의 cityId·cityName).
 *
 * @param cityId 도시 ID (목록 조회 cityId 조건에 그대로 넣음)
 * @param name   도시 이름 (B findBasicInfo().cityName)
 */
public record CityOptionResponse(Long cityId, String name) {
}
