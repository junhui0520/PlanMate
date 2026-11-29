package com.planmate.trip.dto;

import java.time.LocalDate;

/**
 * 여행 기본 정보 (TripService.findBasicInfo).
 * - D 경비(BUD-02·03): 인원·날짜·나라 코드. 일수 계산과 나라 코드 -> 통화 변환은 D에서 한다.
 * - D 커뮤니티(PUB-03·04·07): 도시 ID·도시명·지도 제공자·이동수단 (11/29 D와 정함)
 */
public record TripBasicInfo(
        Integer peopleCount,  // 여행 인원 (참여자 수와 별개)
        LocalDate startDate,  // 현지 날짜
        LocalDate endDate,
        String countryCode,   // 여행 도시의 나라 코드 (예: JP)
        Long cityId,          // 여행 도시 ID (공개 여행 복제에 그대로 사용)
        String cityName,      // 도시명 한글 (예: 도쿄)
        String mapProvider,   // "KAKAO" 또는 "GOOGLE"
        String travelMode) {  // 기본 이동수단 "TRANSIT_WALK" 또는 "CAR"

    /**
     * 예전 4칸으로 만드는 방법 (D 테스트가 쓰고 있어 남겨 둠). 새 4칸은 null.
     * 예) new TripBasicInfo(4, 시작일, 종료일, "JP")
     */
    public TripBasicInfo(Integer peopleCount, LocalDate startDate, LocalDate endDate, String countryCode) {
        this(peopleCount, startDate, endDate, countryCode, null, null, null, null);
    }
}