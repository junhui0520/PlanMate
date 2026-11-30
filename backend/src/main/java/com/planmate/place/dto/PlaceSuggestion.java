package com.planmate.place.dto;

/**
 * 자동완성 후보 1개 (PLC-01-01, 최대 5개). 드롭다운에 장소명·주소 일부를 보여 준다.
 * 구글 후보에는 좌표가 없어서 공통 장소 형식(PlaceResponse) 대신 이 모양을 쓴다.
 *
 * @param provider      KAKAO 또는 GOOGLE
 * @param placeId       제공자 장소 ID
 * @param mainText      장소명
 * @param secondaryText 주소 일부 (없을 수 있음)
 */
public record PlaceSuggestion(PlaceResponse.Provider provider, String placeId, String mainText, String secondaryText) {
}
