package com.planmate.route.client;

import com.planmate.place.client.ProviderCall;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 경로·이동시간·요금 외부 API 호출 (RTE-02-01). 경로 외부 호출은 이 클래스에서만 한다.
 * - 국내 대중교통·도보: 카카오맵 대중교통·도보 경로 조회 API (2단계)
 * - 국내 자동차: 카카오모빌리티 길찾기 (2단계)
 * - 해외: 구글 Routes API computeRoutes (3단계)
 *
 * 1단계에서는 아직 어느 제공자도 연결하지 않았다. isConfigured()가 false라서 RouteService는 외부를 부르지 않고
 * 구간을 '미확인'으로 둔다(호출이 없으니 API_CALL_LOG 기록도 없음).
 * 결과는 장소 검색과 같은 ProviderCall로 돌려준다: 성공(경로 없음 포함) / 조회 실패 / 호출 한도 초과를 구분한다.
 */
@Component
public class RouteApiClient {

    /** 이 이동수단·제공자 조합을 부를 키가 설정돼 있는지. TODO(2·3단계): 제공자별 키 확인 */
    public boolean isConfigured(Provider provider, TravelMode travelMode) {
        return false;
    }

    /**
     * 구간 하나의 경로 조회.
     *
     * @param departAt 출발 일시(현지, 앞 일정 종료 시각). 해외(구글)만 쓴다. 없으면 출발 시각 없이 조회
     * @return 성공이면 body가 있다. 경로가 없는 구간(미지원·운행 종료)도 성공 + RouteResult.durationMin = null
     */
    public ProviderCall<RouteResult> findRoute(Provider provider, TravelMode travelMode,
                                               BigDecimal fromLat, BigDecimal fromLng,
                                               BigDecimal toLat, BigDecimal toLng,
                                               LocalDateTime departAt) {
        // TODO(2단계): 카카오맵 대중교통·도보, 카카오모빌리티 자동차
        // TODO(3단계): 구글 Routes computeRoutes (출발 시각, 필드 지정)
        return ProviderCall.failed();
    }

    /**
     * 제공자 응답을 공통 모양으로 바꾼 결과. 없는 값은 null (0으로 채우지 않음).
     * 경로 좌표는 [위도, 경도] 순서.
     */
    public record RouteResult(Integer durationMin, Long distanceM, List<double[]> path, String transitSummary,
                              BigDecimal fareAmount, String fareCurrency, FareBasis fareBasis,
                              Source source, boolean departTimeApplied) {
    }
}
