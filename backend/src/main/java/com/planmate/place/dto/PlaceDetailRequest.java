package com.planmate.place.dto;

import java.math.BigDecimal;

/**
 * 장소 상세 요청 (PLC-02-01). 화면이 누른 장소의 값을 그대로 보낸다.
 *
 * @param tripId       여행 ID (참여자 확인·여행 도시의 지도 제공자)
 * @param provider     KAKAO / GOOGLE (ADDRESS는 상세 없음)
 * @param placeId      제공자 장소 ID
 * @param name         장소명. 카카오는 이 이름으로 다시 찾는다(장소 ID 조회 API가 없음). 구글은 쓰지 않는다
 * @param lat          위도. 카카오가 다시 찾을 때 중심 좌표
 * @param lng          경도
 * @param category     카테고리 코드. 카카오에서 다시 찾지 못했을 때 권장 체류시간에 쓴다
 * @param sessionToken 구글 자동완성 세션 토큰 (검색 화면에서 열 때만)
 */
public record PlaceDetailRequest(Long tripId, String provider, String placeId, String name,
                                 BigDecimal lat, BigDecimal lng, String category, String sessionToken) {
}
