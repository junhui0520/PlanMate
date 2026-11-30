package com.planmate.route.service;

import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.entity.RouteSegment.TravelMode;
import com.planmate.route.service.RouteService.SegmentKey;
import com.planmate.route.service.RouteService.SegmentPlace;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * RTE-02-01 캐시 기준 계산 (외부 호출·DB 없음).
 * 좌표: 서울시청(37.5663, 126.9779), 덕수궁(37.5658, 126.9751, 약 250m), 남산서울타워(37.5512, 126.9882, 약 2km),
 * 도쿄 타워(35.6586, 139.7454), 센소지(35.7148, 139.7967, 약 7.8km).
 */
class RouteServiceKeyTest {

    private static final LocalDateTime DEPART = LocalDateTime.of(2026, 10, 20, 14, 30);

    @Test
    void 직선_700m_이하는_도보로_조회한다() {
        SegmentKey key = RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.KAKAO, "cityhall", "37.5663", "126.9779"),
                        place(Provider.KAKAO, "deoksugung", "37.5658", "126.9751")));

        assertEquals(TravelMode.WALK, key.travelMode());
        assertNull(key.departHour());
    }

    @Test
    void 직선_700m를_넘으면_여행_기본_이동수단으로_조회한다() {
        SegmentKey key = RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.KAKAO, "cityhall", "37.5663", "126.9779"),
                        place(Provider.KAKAO, "namsan", "37.5512", "126.9882")));

        assertEquals(RouteSegment.Provider.KAKAO, key.provider());
        assertEquals(TravelMode.CAR, key.travelMode());
        assertNull(key.departHour());
    }

    @Test
    void 국내_대중교통은_출발_시간대를_기준에_넣지_않는다() {
        SegmentKey key = RouteService.keyOf(Trip.TravelMode.TRANSIT_WALK,
                segment(place(Provider.KAKAO, "cityhall", "37.5663", "126.9779"),
                        place(Provider.KAKAO, "namsan", "37.5512", "126.9882")));

        assertEquals(TravelMode.TRANSIT_WALK, key.travelMode());
        assertNull(key.departHour());
    }

    @Test
    void 해외_대중교통만_출발_시간대_1시간_단위를_기준에_넣는다() {
        SegmentKey transit = RouteService.keyOf(Trip.TravelMode.TRANSIT_WALK,
                segment(place(Provider.GOOGLE, "tokyo-tower", "35.6586", "139.7454"),
                        place(Provider.GOOGLE, "sensoji", "35.7148", "139.7967")));
        SegmentKey car = RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.GOOGLE, "tokyo-tower", "35.6586", "139.7454"),
                        place(Provider.GOOGLE, "sensoji", "35.7148", "139.7967")));

        assertEquals(14, transit.departHour());
        assertNull(car.departHour());
    }

    @Test
    void 조회할_수_없는_구간은_기준이_없다() {
        // 제공자가 섞임
        assertNull(RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.GOOGLE, "tokyo-tower", "35.6586", "139.7454"),
                        place(Provider.KAKAO, "namsan", "37.5512", "126.9882"))));
        // 장소 ID 없는 주소
        assertNull(RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.ADDRESS, null, "37.5663", "126.9779"),
                        place(Provider.ADDRESS, null, "37.5512", "126.9882"))));
        // 위치 미확인
        assertNull(RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.KAKAO, "cityhall", null, null),
                        place(Provider.KAKAO, "namsan", "37.5512", "126.9882"))));
        // (0, 0) = 위치 미확인
        assertNull(RouteService.keyOf(Trip.TravelMode.CAR,
                segment(place(Provider.KAKAO, "cityhall", "0", "0"),
                        place(Provider.KAKAO, "namsan", "37.5512", "126.9882"))));
    }

    private static SegmentRequest segment(SegmentPlace from, SegmentPlace to) {
        return new SegmentRequest(1L, 2L, from, to, DEPART);
    }

    private static SegmentPlace place(Provider provider, String placeId, String lat, String lng) {
        return new SegmentPlace(provider, placeId,
                lat == null ? null : new BigDecimal(lat), lng == null ? null : new BigDecimal(lng));
    }
}
