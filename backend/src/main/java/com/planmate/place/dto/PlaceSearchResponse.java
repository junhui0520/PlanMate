package com.planmate.place.dto;

import java.util.List;

/**
 * 장소 키워드 검색 결과 한 페이지 (PLC-01-01). 처음 10개, 끝까지 내리면 nextCursor로 다음 10개.
 *
 * @param places     결과 (장소 ID·좌표가 없는 결과는 빠져 있다). 0개면 '결과 없음'
 * @param nextCursor 다음 페이지 위치. 더 없으면 null
 */
public record PlaceSearchResponse(List<Item> places, String nextCursor) {

    /**
     * 결과 카드 1개.
     *
     * @param place          공통 장소 형식 (PLC-01-02)
     * @param distanceMeters 여행 도시 중심에서의 직선거리(m). 카드에 "1.2km"·"850m"로 표시
     * @param farFromCenter  도시 중심에서 100km 넘음 (경고만, 저장은 허용)
     */
    public record Item(PlaceResponse place, Long distanceMeters, boolean farFromCenter) {
    }
}
