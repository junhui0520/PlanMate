package com.planmate.route.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.route.dto.TransportModeRequest;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Arrays;

/**
 * 여행 기본 이동수단 (RTE-01-01). 약속: contracts/route.yaml
 *
 * - 여행당 하나: 대중교통+도보(TRANSIT_WALK, 기본값) / 자동차(CAR). 구간별 혼합은 후속.
 * - TRIP.TRAVEL_MODE는 B의 테이블이라 B의 TripService.changeTravelMode로 바꾼다(11/29 B와 정함).
 *   그쪽에서 소유자·편집 참여자 확인(아니면 EDIT_PERMISSION_DENIED "편집 권한이 없어요."), 저장,
 *   다른 참여자 화면 전파(TRIP_INFO), 여행 전체 구간 다시 넘기기(RouteService.requestSegments)를 한다.
 * - 이동수단이 구간 캐시 기준이라 바꾸면 모든 구간이 새로 조회되고, 조회 중인 구간은 '경로 확인 중'으로 보인다.
 * - 이전 AI 추천안은 오래된 결과가 된다(AIT-06 적용 때 막음).
 *
 * TODO(V02 결과 뒤): 도시·제공자별로 지원하지 않는 이동수단은 고를 수 없게 막는다
 *   ("이 도시에서는 자동차 경로를 지원하지 않아요."). 지금은 두 방식 모두 고를 수 있다.
 */
@Service
@RequiredArgsConstructor
public class TransportModeService {

    private final TripService tripService;

    /** RTE-01-01 기본 이동수단 바꾸기. 바꾼 이동수단을 돌려준다 */
    public Trip.TravelMode change(Long tripId, Long memberId, TransportModeRequest request) {
        Trip.TravelMode travelMode = requireTravelMode(request == null ? null : request.travelMode());
        tripService.changeTravelMode(tripId, memberId, travelMode);
        return travelMode;
    }

    // TRANSIT_WALK / CAR 중 하나 (WALK는 구간 조회 안에서만 쓰는 값이라 고를 수 없음)
    private static Trip.TravelMode requireTravelMode(String value) {
        if (value == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String normalized = value.strip();
        return Arrays.stream(Trip.TravelMode.values())
                .filter(mode -> mode.name().equals(normalized))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));
    }
}
