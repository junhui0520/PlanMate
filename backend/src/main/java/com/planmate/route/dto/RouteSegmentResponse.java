package com.planmate.route.dto;

import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 구간 이동 정보 = 공통 구간 형식 (RTE-02-01). B 시간표·지도(PLC-03-03)·AI(AIT-02)·D 공개 화면이 같은 값을 쓴다.
 * - 방문 항목 기준으로 돌려준다(fromVisitId -> toVisitId). 같은 장소 구간이면 여러 방문이 같은 캐시 값을 받는다.
 * - 미확인이면 이동시간·거리·경로·요금이 비어 있다(0으로 채우지 않음).
 * - '예상' 표시 = travelMode가 TRANSIT_WALK이고 departTimeApplied = false (국내 대중교통은 항상 예상).
 * - D 공개 화면에는 forPublic()으로 요금을 뺀 값을 준다(R11, PUB-01-02).
 * - 미확인이면 unknownReason에 이유를 넣는다(RTE-02-01 오류 문구: 한도 초과 / 경로 없음 / 조회 실패).
 *   이유를 모르는 미확인(아직 조회 전, 조회할 수 없는 구간, 실패 기억 기간이 지남)은 null이고 화면은 "이동시간 미확인".
 */
public record RouteSegmentResponse(
        Long fromVisitId,
        Long toVisitId,
        Provider provider,          // 출발·도착 장소의 지도 제공자 (KAKAO / GOOGLE)
        String fromPlaceId,
        String toPlaceId,
        TravelMode travelMode,      // TRANSIT_WALK / CAR / WALK(직선 700m 이하)
        Status status,              // CONFIRMED 확인 / UNKNOWN 미확인 / CHECKING 경로 확인 중
        Integer durationMin,        // 이동시간(분). 미확인이면 null
        Long distanceM,             // 거리(m)
        List<LatLng> path,          // 경로 좌표. 없으면 빈 목록
        String transitSummary,      // 대중교통 안내 (노선·환승 수)
        BigDecimal fareAmount,      // 요금. 없으면 null = '요금 미확인'
        String fareCurrency,        // KRW / JPY 등
        FareBasis fareBasis,        // PER_PERSON / PER_VEHICLE
        Source source,              // 출처 KAKAO / KAKAO_MOBILITY / GOOGLE ("경로 정보: Google" 표시용)
        LocalDateTime fetchedAt,    // 조회 시각
        Boolean departTimeApplied,  // 출발 시각 반영 여부. false면 '예상'
        UnknownReason unknownReason // 미확인 이유. 확인·경로 확인 중이거나 이유를 모르면 null
) {

    /**
     * 이유 없이(null) 만드는 생성자. 미확인 이유를 쓰지 않는 곳(테스트·다른 파트 코드)이 예전 모양 그대로 만들 수 있게 둔다.
     */
    public RouteSegmentResponse(Long fromVisitId, Long toVisitId, Provider provider, String fromPlaceId,
                                String toPlaceId, TravelMode travelMode, Status status, Integer durationMin,
                                Long distanceM, List<LatLng> path, String transitSummary, BigDecimal fareAmount,
                                String fareCurrency, FareBasis fareBasis, Source source, LocalDateTime fetchedAt,
                                Boolean departTimeApplied) {
        this(fromVisitId, toVisitId, provider, fromPlaceId, toPlaceId, travelMode, status, durationMin, distanceM,
                path, transitSummary, fareAmount, fareCurrency, fareBasis, source, fetchedAt, departTimeApplied, null);
    }

    /** 구간 상태 (RTE-02-01). DB에는 저장하지 않는다(11/23 결정) */
    public enum Status {
        CONFIRMED, // 확인: 조회 결과에 이동시간이 있음
        UNKNOWN,   // 미확인: 조회 실패·결과 없음·아직 조회 전 -> "이동시간 미확인" [다시 조회]
        CHECKING   // 경로 확인 중: 지금 서버가 조회하고 있음 -> "경로 확인 중..."
    }

    /**
     * 미확인 이유 (RTE-02-01 오류 문구). DB에는 저장하지 않는다.
     * 경로 없음은 저장된 결과(이동시간 없음)로 알고, 한도 초과·조회 실패는 서버 메모리의 실패 기억(FAILURE_HOLD 10분)으로 안다.
     */
    public enum UnknownReason {
        RATE_LIMITED, // 한도 초과(제공자 HTTP 429) -> "경로 조회 요청이 많아요. 잠시 후 다시 조회해 주세요."
        NO_ROUTE,     // 경로 없음(정상 응답인데 경로가 없음: 미지원·운행 종료) -> "이 구간은 경로 정보가 없어요."
        FAILED        // 조회 실패(시간 초과·오류 응답 등) -> "이동시간 미확인"
    }

    /** 경로 좌표 한 점 */
    public record LatLng(BigDecimal lat, BigDecimal lng) {
    }

    /**
     * D 공개 화면용: 요금 칸을 뺀다 (R11).
     * 미확인 이유는 경로 없음만 넘긴다. 공개 화면에는 [다시 조회]가 없어 보는 사람이 할 수 있는 게 없으므로
     * 한도 초과·조회 실패는 이유 없음(null) = "이동시간 미확인"으로 보인다 (12/03 D 요청)
     */
    public RouteSegmentResponse forPublic() {
        return new RouteSegmentResponse(fromVisitId, toVisitId, provider, fromPlaceId, toPlaceId, travelMode, status,
                durationMin, distanceM, path, transitSummary, null, null, null, source, fetchedAt, departTimeApplied,
                unknownReason == UnknownReason.NO_ROUTE ? UnknownReason.NO_ROUTE : null);
    }
}
