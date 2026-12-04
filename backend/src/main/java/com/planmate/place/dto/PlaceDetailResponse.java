package com.planmate.place.dto;

import java.util.List;

/**
 * 장소 상세 화면에 보여 줄 값 (PLC-02-01, contracts/place.yaml PlaceDetailResponse). 저장하지 않는다(열 때마다 제공자에서 조회).
 * 없는 값은 null이고 화면은 "정보 없음"으로 보여 준다(값을 만들어 넣지 않음).
 *
 * @param status                 OK = 보여 줄 수 있음 / GONE = 제공자에서 사라진 장소("더 이상 확인되지 않는 장소예요.", 구글만)
 * @param place                  제공자에서 다시 받은 공통 장소 형식(이름·주소·좌표·카테고리).
 *                               카카오는 장소 ID로 조회하는 API가 없어 이름·좌표로 다시 찾는데, 못 찾으면 null(화면은 누른 장소 값을 그대로 보여 줌)
 * @param phone                  전화번호 (구글은 국가 번호가 붙은 국제 형식)
 * @param openingHours           영업시간 한 줄. 예: "월~금 오전 10:00~오후 10:00 / 토 오전 10:00~오후 08:00 / 일 휴무".
 *                               카카오는 검색 응답에 영업시간이 없어 항상 null("정보 없음")
 * @param closedDays             휴무일(매주 쉬는 요일, 월요일부터). 예: ["일"]. 쉬는 요일이 없으면 빈 목록(화면 "없음"),
 *                               영업시간을 모르면 null("정보 없음"). 카카오는 항상 null("정보 없음")
 * @param websiteUrl             웹사이트 (구글만, http·https 주소만)
 * @param providerUrl            제공자 장소 페이지 링크. 화면 정보 맨 아래 [자세히 보기] (12/03 B 요청).
 *                               카카오 = 카카오맵 장소 페이지(place_url), 구글 = 구글 지도 장소 페이지(googleMapsUri). http·https 주소만
 * @param recommendedStayMinutes 권장 체류시간(분). 숙소·교통이거나 카테고리를 모르면 null(표시 안 함)
 * @param source                 정보 출처 KAKAO / GOOGLE ("정보 출처: Google")
 */
public record PlaceDetailResponse(
        Status status,
        PlaceResponse place,
        String phone,
        String openingHours,
        List<String> closedDays,
        String websiteUrl,
        String providerUrl,
        Integer recommendedStayMinutes,
        PlaceResponse.Provider source) {

    public enum Status { OK, GONE }
}
