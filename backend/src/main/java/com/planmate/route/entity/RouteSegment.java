package com.planmate.route.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.type.YesNoConverter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * ROUTE_SEGMENT (구간 경로) — 출발 장소 + 도착 장소 + 이동수단(+ 해외 대중교통은 출발 시간대) 기준 경로 캐시 (RTE-02-01).
 * - 여행·방문 항목과 묶지 않는다(같은 구간이면 여러 여행이 같은 행을 쓴다). 그래서 방문 ID 칸이 없다.
 * - 유효 기간 24시간: EXPIRES_AT = FETCHED_AT + 24시간.
 * - 상태 칸은 없다(11/23 결정). 이동시간이 비어 있으면 '미확인', 조회 중은 화면에서만 표시한다.
 * - 이동시간·요금이 없으면 0으로 바꾸지 않고 비워 둔다(RTE-02-01, RTE-03-01).
 */
@Entity
@Table(name = "ROUTE_SEGMENT")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RouteSegment {

    /**
     * 제공자 = 출발·도착 장소의 지도 제공자(출발 제공자·도착 제공자를 합침).
     * DB설계서 v7에 허용값이 적혀 있지 않아 장소 식별값의 제공자(CITY.MAP_PROVIDER와 같은 값)로 둔다.
     * 한 여행 안에서 제공자를 섞지 않으므로 출발·도착 제공자는 항상 같다.
     */
    public enum Provider {
        KAKAO, GOOGLE
    }

    /** 이동수단 (DB설계서 허용값). WALK = 직선 700m 이하 구간 (RTE-02-01) */
    public enum TravelMode {
        TRANSIT_WALK, CAR, WALK
    }

    /** 요금 기준 (DB설계서 허용값). 대중교통 = 1인, 통행료·택시 = 차량 전체 (RTE-03-01) */
    public enum FareBasis {
        PER_PERSON, PER_VEHICLE
    }

    /** 출처 (DB설계서 허용값). 국내 대중교통·도보 = KAKAO, 국내 자동차 = KAKAO_MOBILITY, 해외 = GOOGLE */
    public enum Source {
        KAKAO, KAKAO_MOBILITY, GOOGLE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_ROUTE_SEGMENT_GEN")
    @SequenceGenerator(name = "SEQ_ROUTE_SEGMENT_GEN", sequenceName = "SEQ_ROUTE_SEGMENT", allocationSize = 1)
    @Column(name = "SEGMENT_ID")
    private Long segmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "PROVIDER", nullable = false, length = 10, updatable = false)
    private Provider provider;

    @Column(name = "FROM_PLACE_ID", nullable = false, length = 300, updatable = false)
    private String fromPlaceId;

    @Column(name = "TO_PLACE_ID", nullable = false, length = 300, updatable = false)
    private String toPlaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "TRAVEL_MODE", nullable = false, length = 15, updatable = false)
    private TravelMode travelMode;

    // 해외 대중교통만 0~23 (1시간 단위). 나머지는 비움
    @Column(name = "DEPART_HOUR", updatable = false)
    private Integer departHour;

    // 미확인이면 비움 (0으로 저장하지 않음)
    @Column(name = "DURATION_MIN")
    private Integer durationMin;

    @Column(name = "DISTANCE_M")
    private Long distanceM;

    // 경로 좌표 JSON: [[위도, 경도], ...]
    @Lob
    @Column(name = "PATH")
    private String path;

    // 노선·환승 수 (예: "지하철 2호선 -> 버스 472, 환승 1회")
    @Column(name = "TRANSIT_SUMMARY", length = 500)
    private String transitSummary;

    // 요금이 없으면 비움 = '요금 미확인' (0원으로 바꾸지 않음). 도보는 0 = 실제 무료
    @Column(name = "FARE_AMOUNT", precision = 15, scale = 2)
    private BigDecimal fareAmount;

    @Column(name = "FARE_CURRENCY", length = 3, columnDefinition = "CHAR(3)")
    private String fareCurrency;

    @Enumerated(EnumType.STRING)
    @Column(name = "FARE_BASIS", length = 12)
    private FareBasis fareBasis;

    @Enumerated(EnumType.STRING)
    @Column(name = "SOURCE", length = 15)
    private Source source;

    // 출발 시각을 넣어 조회했는지. 국내 대중교통은 항상 N -> 화면에 '예상'
    @Convert(converter = YesNoConverter.class)
    @Column(name = "DEPART_TIME_APPLIED", nullable = false, length = 1)
    private Boolean departTimeApplied;

    @Column(name = "FETCHED_AT", nullable = false)
    private LocalDateTime fetchedAt;

    @Column(name = "EXPIRES_AT", nullable = false)
    private LocalDateTime expiresAt;

    private RouteSegment(Provider provider, String fromPlaceId, String toPlaceId, TravelMode travelMode,
                         Integer departHour) {
        this.provider = provider;
        this.fromPlaceId = fromPlaceId;
        this.toPlaceId = toPlaceId;
        this.travelMode = travelMode;
        this.departHour = departHour;
    }

    /** 처음 조회한 구간. 값은 apply로 채운다 */
    public static RouteSegment create(Provider provider, String fromPlaceId, String toPlaceId,
                                      TravelMode travelMode, Integer departHour, Result result,
                                      LocalDateTime fetchedAt, LocalDateTime expiresAt) {
        RouteSegment segment = new RouteSegment(provider, fromPlaceId, toPlaceId, travelMode, departHour);
        segment.apply(result, fetchedAt, expiresAt);
        return segment;
    }

    /** 다시 조회한 결과로 덮어쓴다 (캐시 기준 칸은 그대로) */
    public void apply(Result result, LocalDateTime fetchedAt, LocalDateTime expiresAt) {
        this.durationMin = result.durationMin();
        this.distanceM = result.distanceM();
        this.path = result.path();
        this.transitSummary = result.transitSummary();
        this.fareAmount = result.fareAmount();
        this.fareCurrency = result.fareCurrency();
        this.fareBasis = result.fareBasis();
        this.source = result.source();
        this.departTimeApplied = result.departTimeApplied();
        this.fetchedAt = fetchedAt;
        this.expiresAt = expiresAt;
    }

    /** 아직 유효한지 (만료 시각 전) */
    public boolean isValidAt(LocalDateTime now) {
        return expiresAt.isAfter(now);
    }

    /** 이동시간이 있으면 '확인', 비어 있으면 '미확인' */
    public boolean hasDuration() {
        return durationMin != null;
    }

    /**
     * 조회 결과 한 건(저장할 값). path는 JSON 문자열로 바꾼 뒤 넘긴다.
     * departTimeApplied가 null이면 false(N)로 둔다.
     */
    public record Result(Integer durationMin, Long distanceM, String path, String transitSummary,
                         BigDecimal fareAmount, String fareCurrency, FareBasis fareBasis,
                         Source source, Boolean departTimeApplied) {

        public Result {
            departTimeApplied = Boolean.TRUE.equals(departTimeApplied);
        }
    }
}
