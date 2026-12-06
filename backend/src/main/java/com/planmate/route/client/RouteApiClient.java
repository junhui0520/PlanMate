package com.planmate.route.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.planmate.place.client.ProviderCall;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 경로·이동시간·요금 외부 API 호출 (RTE-02-01). 경로 외부 호출은 이 클래스에서만 한다. 키는 서버에서만 쓴다.
 * - 국내 대중교통: 카카오맵 "대중교통 경로 조회" GET https://dapi.kakao.com/v2/routing/publictraffic
 * - 국내 도보(직선 700m 이하): 카카오맵 "도보 경로 조회" GET https://dapi.kakao.com/v2/routing/walk
 * - 국내 자동차: 카카오모빌리티 "자동차 길찾기" GET https://apis-navi.kakaomobility.com/v1/directions
 * - 해외: 구글 Routes API computeRoutes POST https://routes.googleapis.com/directions/v2:computeRoutes
 *
 * 세 카카오 API 모두 카카오디벨로퍼스 앱의 REST API 키로 인증한다(Authorization: KakaoAK {키}).
 * 그래서 장소 검색과 같은 키(planmate.place.kakao-rest-api-key)를 쓴다.
 * 카카오 좌표는 x = 경도, y = 위도. 경로 좌표는 [x, y]로 오고, 이 클래스가 [위도, 경도]로 바꿔 돌려준다.
 *
 * 구글은 장소 검색과 같은 서버 키(planmate.place.google-api-key)를 쓴다. 구글 클라우드에서 Routes API를 켜 둬야 한다.
 * 구글 computeRoutes 문서 기준 (2026-12-01 확인)
 * - 헤더 X-Goog-Api-Key, X-Goog-FieldMask(필수. 운영에서 * 금지라 쓰는 칸만 적는다)
 * - 이동 방식 TRANSIT / DRIVE / WALK. routingPreference는 DRIVE에만 쓸 수 있고, TRAFFIC_AWARE를 쓰면 Pro 요금이라 넣지 않는다
 * - 출발 시각 departureTime: RFC3339 UTC("Z"). 대중교통만 지난 시각을 받고, 지금부터 7일 전 ~ 100일 뒤까지
 * - duration은 "165s"처럼 초 글자(소수 가능), 경로가 없으면 routes가 비어 온다
 * - 대중교통 요금 travelAdvisory.transitFare는 모든 단계 요금을 알 때만 온다
 * - 통행료(extraComputations TOLLS)는 Enterprise 요금이라 요청하지 않는다(해외 자동차 통행료는 '요금 미확인')
 * - 도보(WALK) 경로는 베타라 인도·보행로가 빠질 수 있고, 화면에 경고를 꼭 보여 줘야 한다(SegmentInfo.tsx)
 * - 이용 조건상 경로 결과를 저장할 수 없다. RouteService가 저장하지 않고 보여 줄 때마다 부른다
 * - 대중교통 정보가 없는 나라(예: 일본)는 TRANSIT으로 물으면 시내는 걷는 단계만, 먼 거리는 빈 응답이 온다
 *   (12/07 후쿠오카로 확인). 이때는 자동차로 한 번 더 불러 '자동차 기준 예상'으로 쓴다(google 메서드 설명)
 *
 * 결과(ProviderCall): 성공 / 조회 실패 / 호출 한도 초과(429)를 나눈다.
 * 경로가 없는 구간(결과 없음, 출발·도착이 같음 등)은 성공 + durationMin = null(미확인)이다.
 */
@Slf4j
@Component
public class RouteApiClient {

    static final String TRANSIT_URL = "https://dapi.kakao.com/v2/routing/publictraffic"
            + "?start_x={sx}&start_y={sy}&end_x={ex}&end_y={ey}";
    static final String WALK_URL = "https://dapi.kakao.com/v2/routing/walk"
            + "?start_x={sx}&start_y={sy}&end_x={ex}&end_y={ey}";
    // 대안 경로 없이 추천 경로 1개. 경로선을 그리려면 도로 좌표가 필요해서 summary=false.
    // 좌표 사이 쉼표는 주소 틀에 그대로 두어 바뀌지 않게 한다("경도,위도")
    static final String CAR_URL = "https://apis-navi.kakaomobility.com/v1/directions"
            + "?origin={ox},{oy}&destination={dx},{dy}&priority=RECOMMEND&alternatives=false"
            + "&road_details=false&summary=false";

    static final String GOOGLE_ROUTES_URL = "https://routes.googleapis.com/directions/v2:computeRoutes";
    /*
     * 쓰는 칸만 (요청 기능이 기본이라 Compute Routes Essentials 요금. 응답 칸은 요금 단계를 바꾸지 않음, SKU 표)
     * - 경로 1개의 시간·거리·경로선, 대중교통 요금
     * - 대중교통 노선 요약용: 단계별 노선 이름·짧은 이름·차량(종류·이름)
     */
    static final String GOOGLE_FIELD_MASK = "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline,"
            + "routes.travelAdvisory.transitFare,"
            + "routes.legs.steps.transitDetails.transitLine.name,"
            + "routes.legs.steps.transitDetails.transitLine.nameShort,"
            + "routes.legs.steps.transitDetails.transitLine.vehicle";
    // 노선·차량 이름을 한국어로 받는다(없으면 구글이 가까운 언어로 줌)
    static final String GOOGLE_LANGUAGE = "ko";
    /** 대중교통 정보가 없어 자동차 시간으로 대신한 구간의 노선 요약 자리 글자 (구간 상세에 보임, 12/07 결정) */
    static final String CAR_ESTIMATE_SUMMARY = "대중교통 정보 없음 · 자동차 기준 예상";
    /** 구글 대중교통 출발 시각을 받는 범위 (문서: 지금부터 7일 전 ~ 100일 뒤) */
    static final Duration GOOGLE_DEPART_PAST_LIMIT = Duration.ofDays(7);
    static final Duration GOOGLE_DEPART_FUTURE_LIMIT = Duration.ofDays(100);

    /** 경로 좌표를 이보다 많이 받으면 고르게 줄여 저장한다(처음·끝 점은 남김) */
    static final int MAX_PATH_POINTS = 1000;
    /** TRANSIT_SUMMARY 칸 길이 (VARCHAR2(500 CHAR)) */
    static final int MAX_SUMMARY_LENGTH = 500;
    static final String KRW = "KRW";

    private static final int TOO_MANY_REQUESTS = 429;

    private final RestClient restClient;
    private final String kakaoApiKey;
    private final String googleApiKey;

    /**
     * 스프링이 쓰는 생성자. 키가 없어도 서버는 켜진다.
     * 카카오 키가 없으면 국내 구간을, 구글 키가 없으면 해외 구간을 부르지 않는다('미확인')
     */
    @Autowired
    public RouteApiClient(@Value("${planmate.place.kakao-rest-api-key:}") String kakaoApiKey,
                          @Value("${planmate.place.google-api-key:}") String googleApiKey) {
        this(defaultRestClientBuilder(), kakaoApiKey, googleApiKey);
    }

    /** 테스트용 - 국내만 (MockRestServiceServer.bindTo(builder)로 묶은 builder를 받는다) */
    RouteApiClient(RestClient.Builder restClientBuilder, String kakaoApiKey) {
        this(restClientBuilder, kakaoApiKey, "");
    }

    /** 테스트용 */
    RouteApiClient(RestClient.Builder restClientBuilder, String kakaoApiKey, String googleApiKey) {
        this.restClient = restClientBuilder.build();
        this.kakaoApiKey = kakaoApiKey == null ? "" : kakaoApiKey.strip();
        this.googleApiKey = googleApiKey == null ? "" : googleApiKey.strip();
    }

    // 장소 검색 클라이언트와 같은 방식: 연결 5초·읽기 10초
    private static RestClient.Builder defaultRestClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requestFactory);
    }

    /** 이 이동수단·제공자 조합을 부를 키가 있는지 (국내 = 카카오 키, 해외 = 구글 키) */
    public boolean isConfigured(Provider provider, TravelMode travelMode) {
        if (provider == null || travelMode == null) {
            return false;
        }
        return switch (provider) {
            case KAKAO -> !kakaoApiKey.isEmpty();
            case GOOGLE -> !googleApiKey.isEmpty();
        };
    }

    /**
     * 구간 하나의 경로 조회.
     *
     * @param departAt 출발 일시(현지, 앞 일정 종료 시각). 해외(구글) 대중교통만 쓴다. 카카오 세 API는 출발 시각을 받지 않는다
     * @param timezone 여행 도시의 IANA 시간대(예: Asia/Tokyo). 해외 대중교통 출발 시각을 바꾸는 데 쓴다. 모르면 null(출발 시각 없이 조회)
     * @return 성공이면 body가 있다. 경로가 없는 구간도 성공 + RouteResult.durationMin = null
     */
    public ProviderCall<RouteResult> findRoute(Provider provider, TravelMode travelMode,
                                               BigDecimal fromLat, BigDecimal fromLng,
                                               BigDecimal toLat, BigDecimal toLng,
                                               LocalDateTime departAt, String timezone) {
        if (!isConfigured(provider, travelMode)) {
            log.warn("구간 경로 조회 실패: provider={}, mode={}, reason=NOT_CONFIGURED", provider, travelMode);
            return ProviderCall.failed();
        }
        if (fromLat == null || fromLng == null || toLat == null || toLng == null) {
            return ProviderCall.failed(); // 부르는 쪽에서 걸러 오지만 한 번 더 막는다
        }
        if (provider == Provider.GOOGLE) {
            return google(travelMode, fromLat, fromLng, toLat, toLng,
                    googleDepartureTime(travelMode, departAt, timezone, Instant.now()));
        }
        return switch (travelMode) {
            case TRANSIT_WALK -> kakaoTransit(fromLat, fromLng, toLat, toLng);
            case WALK -> kakaoWalk(fromLat, fromLng, toLat, toLng);
            case CAR -> kakaoCar(fromLat, fromLng, toLat, toLng);
        };
    }

    // ===== 카카오맵 대중교통 =====

    private ProviderCall<RouteResult> kakaoTransit(BigDecimal fromLat, BigDecimal fromLng,
                                                   BigDecimal toLat, BigDecimal toLng) {
        TransitResponse body;
        try {
            body = restClient.get()
                    .uri(TRANSIT_URL, fromLng.toPlainString(), fromLat.toPlainString(),
                            toLng.toPlainString(), toLat.toPlainString())
                    .header("Authorization", "KakaoAK " + kakaoApiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(TransitResponse.class);
        } catch (RestClientException e) {
            return failure("카카오 대중교통", e);
        }
        if (body == null || body.status() == null) {
            log.warn("구간 경로 조회 실패: api=카카오 대중교통, reason=EMPTY_BODY");
            return ProviderCall.failed();
        }
        return toTransitResult(body);
    }

    /**
     * 대중교통 응답 -> 공통 결과.
     * - status OK: 경로 목록 중 소요 시간이 가장 짧은 경로 1개를 쓴다
     * - 출발·도착 노드 없음·같은 지점·결과 없음: 성공 + 미확인 (경로가 없는 구간)
     * - INVALID_REQUEST 등 그 밖의 값: 조회 실패(다음 요청 때 다시 부름)
     */
    static ProviderCall<RouteResult> toTransitResult(TransitResponse body) {
        switch (body.status()) {
            case "OK" -> {
                // 아래에서 처리
            }
            case "STARTNODES_NULL", "ENDNODES_NULL", "EQUAL_POINTS", "NO_RESULTS" -> {
                return ProviderCall.ok(RouteResult.notFound(Source.KAKAO));
            }
            default -> {
                log.warn("구간 경로 조회 실패: api=카카오 대중교통, reason=STATUS_{}", body.status());
                return ProviderCall.failed();
            }
        }
        TransitRoute fastest = body.routesOrEmpty().stream()
                .filter(route -> route.properties() != null && route.properties().totalTime() != null)
                .min(Comparator.comparingInt(route -> route.properties().totalTime()))
                .orElse(null);
        if (fastest == null) {
            return ProviderCall.ok(RouteResult.notFound(Source.KAKAO));
        }
        TransitRouteProperties props = fastest.properties();
        List<double[]> path = new ArrayList<>();
        for (TransitStep step : fastest.stepsOrEmpty()) {
            if (step.path() != null) {
                addXyPoints(path, step.path().points());
            }
        }
        BigDecimal fare = props.fare() == null || props.fare().value() == null
                ? null : BigDecimal.valueOf(props.fare().value());
        return ProviderCall.ok(new RouteResult(minutesOf(props.totalTime()), metersOf(props.totalDistance()),
                thin(path), transitSummary(fastest), fare, fare == null ? null : KRW,
                fare == null ? null : FareBasis.PER_PERSON, Source.KAKAO, false));
    }

    // "버스 76 → 지하철 신분당선 · 환승 1회" (도보만이면 "도보")
    static String transitSummary(TransitRoute route) {
        List<String> rides = new ArrayList<>();
        for (TransitStep step : route.stepsOrEmpty()) {
            StepProperties props = step.properties();
            if (props == null || props.type() == null || "WALKING".equals(props.type())) {
                continue;
            }
            String label = "SUBWAY".equals(props.type()) ? "지하철" : "버스";
            String name = props.vehiclesOrEmpty().stream()
                    .map(Vehicle::name).filter(Objects::nonNull).filter(n -> !n.isBlank())
                    .findFirst().orElse(null);
            rides.add(name == null ? label : label + " " + name);
        }
        String text = rides.isEmpty() ? "도보" : String.join(" → ", rides);
        Integer transfers = route.properties().transfers();
        if (!rides.isEmpty() && transfers != null) {
            text += " · 환승 " + transfers + "회";
        }
        return cut(text);
    }

    // ===== 카카오맵 도보 =====

    private ProviderCall<RouteResult> kakaoWalk(BigDecimal fromLat, BigDecimal fromLng,
                                                BigDecimal toLat, BigDecimal toLng) {
        WalkResponse body;
        try {
            body = restClient.get()
                    .uri(WALK_URL, fromLng.toPlainString(), fromLat.toPlainString(),
                            toLng.toPlainString(), toLat.toPlainString())
                    .header("Authorization", "KakaoAK " + kakaoApiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(WalkResponse.class);
        } catch (RestClientException e) {
            return failure("카카오 도보", e);
        }
        if (body == null || body.status() == null) {
            log.warn("구간 경로 조회 실패: api=카카오 도보, reason=EMPTY_BODY");
            return ProviderCall.failed();
        }
        return toWalkResult(body);
    }

    /**
     * 도보 응답 -> 공통 결과.
     * - status OK: 전체 거리·시간, legs의 단계 좌표
     * - 같은 지점·주변 도로 없음·너무 멂·결과 없음 등: 성공 + 미확인
     */
    static ProviderCall<RouteResult> toWalkResult(WalkResponse body) {
        if (!"OK".equals(body.status()) || body.route() == null || body.route().properties() == null) {
            return ProviderCall.ok(RouteResult.notFound(Source.KAKAO));
        }
        WalkRoute route = body.route();
        List<double[]> path = new ArrayList<>();
        for (WalkLeg leg : route.legsOrEmpty()) {
            for (WalkStep step : leg.stepsOrEmpty()) {
                if (step.path() != null) {
                    addXyPoints(path, step.path().points());
                }
            }
        }
        return ProviderCall.ok(new RouteResult(minutesOf(route.properties().totalTime()),
                metersOf(route.properties().totalDistance()), thin(path), null, null, null, null,
                Source.KAKAO, false));
    }

    // ===== 카카오모빌리티 자동차 =====

    private ProviderCall<RouteResult> kakaoCar(BigDecimal fromLat, BigDecimal fromLng,
                                               BigDecimal toLat, BigDecimal toLng) {
        CarResponse body;
        try {
            body = restClient.get()
                    .uri(CAR_URL, fromLng.toPlainString(), fromLat.toPlainString(),
                            toLng.toPlainString(), toLat.toPlainString())
                    .header("Authorization", "KakaoAK " + kakaoApiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(CarResponse.class);
        } catch (RestClientException e) {
            return failure("카카오모빌리티 자동차", e);
        }
        if (body == null) {
            log.warn("구간 경로 조회 실패: api=카카오모빌리티 자동차, reason=EMPTY_BODY");
            return ProviderCall.failed();
        }
        return toCarResult(body);
    }

    /**
     * 자동차 응답 -> 공통 결과.
     * - routes[0].result_code 0(길찾기 성공): 요약의 거리·시간, 도로 좌표, 통행 요금(차 한 대, RTE-03)
     * - 그 밖의 result_code: 성공 + 미확인 (경로가 없는 구간)
     */
    static ProviderCall<RouteResult> toCarResult(CarResponse body) {
        CarRoute route = body.routes() == null || body.routes().isEmpty() ? null : body.routes().get(0);
        if (route == null || route.resultCode() == null || route.resultCode() != 0 || route.summary() == null) {
            return ProviderCall.ok(RouteResult.notFound(Source.KAKAO_MOBILITY));
        }
        CarSummary summary = route.summary();
        List<double[]> path = new ArrayList<>();
        for (CarSection section : route.sectionsOrEmpty()) {
            for (CarRoad road : section.roadsOrEmpty()) {
                addFlatXy(path, road.vertexes());
            }
        }
        Integer toll = summary.fare() == null ? null : summary.fare().toll();
        BigDecimal fare = toll == null ? null : BigDecimal.valueOf(toll);
        return ProviderCall.ok(new RouteResult(minutesOf(summary.duration()), metersOf(summary.distance()),
                thin(path), null, fare, fare == null ? null : KRW, fare == null ? null : FareBasis.PER_VEHICLE,
                Source.KAKAO_MOBILITY, false));
    }

    // ===== 구글 Routes (해외) =====

    /**
     * 구글 경로 조회. 대중교통으로 물었는데 대중교통 경로를 못 받으면(대중교통 정보가 없는 나라, 예: 일본)
     * 자동차(DRIVE)로 한 번 더 불러 '자동차 기준 예상'으로 돌려준다(12/07 결정).
     * - 못 받은 경우 = 걷는 단계만 온 경로(시내, 예: 하카타역 -> 텐진역) 또는 경로 없음(먼 거리, 예: 후쿠오카 -> 유후인)
     * - 자동차 경로도 없으면 경로 없음(미확인), 자동차 호출이 실패하면 그 실패(한도 초과·조회 실패)를 그대로 돌려준다
     * - 이때 구글을 2번 부르므로 결과의 apiCalls = 2 (API_CALL_LOG 호출 수)
     */
    private ProviderCall<RouteResult> google(TravelMode travelMode, BigDecimal fromLat, BigDecimal fromLng,
                                             BigDecimal toLat, BigDecimal toLng, Instant departureTime) {
        ProviderCall<GoogleRoutesResponse> call = requestGoogle(googleTravelMode(travelMode),
                fromLat, fromLng, toLat, toLng, departureTime);
        if (!call.succeeded()) {
            return call.rateLimited() ? ProviderCall.limited() : ProviderCall.failed();
        }
        if (travelMode == TravelMode.TRANSIT_WALK && noTransitRoute(call.body())) {
            ProviderCall<GoogleRoutesResponse> car = requestGoogle(googleTravelMode(TravelMode.CAR),
                    fromLat, fromLng, toLat, toLng, null);
            if (!car.succeeded()) {
                return car.rateLimited() ? ProviderCall.limited() : ProviderCall.failed();
            }
            return toCarEstimateResult(car.body());
        }
        return toGoogleResult(call.body(), travelMode, departureTime != null);
    }

    // 구글 computeRoutes 호출 1번. 성공이면 응답(경로가 없으면 빈 응답), 실패면 실패(한도 초과 구분)
    private ProviderCall<GoogleRoutesResponse> requestGoogle(String googleMode, BigDecimal fromLat, BigDecimal fromLng,
                                                             BigDecimal toLat, BigDecimal toLng, Instant departureTime) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("origin", googleWaypoint(fromLat, fromLng));
        body.put("destination", googleWaypoint(toLat, toLng));
        body.put("travelMode", googleMode);
        body.put("languageCode", GOOGLE_LANGUAGE);
        if (departureTime != null) {
            body.put("departureTime", departureTime.toString()); // 예: 2026-12-20T02:30:00Z
        }
        GoogleRoutesResponse response;
        try {
            response = restClient.post()
                    .uri(GOOGLE_ROUTES_URL)
                    .header("X-Goog-Api-Key", googleApiKey)
                    .header("X-Goog-FieldMask", GOOGLE_FIELD_MASK)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(GoogleRoutesResponse.class);
        } catch (RestClientException e) {
            return failure("구글 경로", e);
        }
        if (response == null) {
            // 경로가 없으면 빈 본문({})이 오지만 본문 자체가 없으면 실패로 본다
            log.warn("구간 경로 조회 실패: api=구글 경로, reason=EMPTY_BODY");
            return ProviderCall.failed();
        }
        return ProviderCall.ok(response);
    }

    /** 대중교통 경로를 못 받았는지: 경로 없음(빈 응답·시간 없음) 또는 걷기만 온 경로 */
    static boolean noTransitRoute(GoogleRoutesResponse response) {
        GoogleRoute route = response.routesOrEmpty().isEmpty() ? null : response.routesOrEmpty().get(0);
        return route == null || minutesOfDuration(route.duration()) == null || isWalkOnly(response);
    }

    /**
     * 대중교통으로 물었는데 걷기만 온 경로인지: 첫 경로에 이동시간이 있고, 대중교통(노선)을 타는 단계가 하나도 없다.
     * 경로가 없거나(빈 응답) 시간이 없으면 false
     */
    static boolean isWalkOnly(GoogleRoutesResponse response) {
        GoogleRoute route = response.routesOrEmpty().isEmpty() ? null : response.routesOrEmpty().get(0);
        if (route == null || minutesOfDuration(route.duration()) == null) {
            return false;
        }
        for (GoogleLeg leg : route.legsOrEmpty()) {
            for (GoogleStep step : leg.stepsOrEmpty()) {
                if (step.transitDetails() != null && step.transitDetails().transitLine() != null) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 대중교통 정보가 없어 자동차로 다시 부른 결과 -> 대중교통 구간의 '예상' 값.
     * 이동시간·거리·경로선은 자동차 값, 요금은 없음('요금 미확인'), 출발 시각 미반영(화면 '(예상)'),
     * 노선 요약 자리에 CAR_ESTIMATE_SUMMARY. 자동차 경로도 없으면 경로 없음(미확인)
     */
    static ProviderCall<RouteResult> toCarEstimateResult(GoogleRoutesResponse response) {
        RouteResult car = toGoogleResult(response, TravelMode.CAR, false).body();
        if (car.durationMin() == null) {
            return ProviderCall.ok(RouteResult.notFound(Source.GOOGLE, 2));
        }
        return ProviderCall.ok(new RouteResult(car.durationMin(), car.distanceM(), car.path(), CAR_ESTIMATE_SUMMARY,
                null, null, null, Source.GOOGLE, false, 2));
    }

    // { "location": { "latLng": { "latitude": .., "longitude": .. } } }
    private static Map<String, Object> googleWaypoint(BigDecimal lat, BigDecimal lng) {
        Map<String, Object> latLng = new LinkedHashMap<>();
        latLng.put("latitude", lat.doubleValue());
        latLng.put("longitude", lng.doubleValue());
        return Map.of("location", Map.of("latLng", latLng));
    }

    static String googleTravelMode(TravelMode travelMode) {
        return switch (travelMode) {
            case TRANSIT_WALK -> "TRANSIT";
            case CAR -> "DRIVE";
            case WALK -> "WALK";
        };
    }

    /**
     * 구글에 넣을 출발 시각. 대중교통이고, 시간대를 알고, 지금부터 7일 전 ~ 100일 뒤 안일 때만 넣는다.
     * 그 밖에는 넣지 않는다(구글이 지금 시각으로 조회, 화면은 '(예상)'). 자동차·도보는 교통 상황을 쓰지 않아 넣지 않는다.
     */
    static Instant googleDepartureTime(TravelMode travelMode, LocalDateTime departAt, String timezone, Instant now) {
        if (travelMode != TravelMode.TRANSIT_WALK || departAt == null || timezone == null || timezone.isBlank()) {
            return null;
        }
        Instant departure;
        try {
            departure = departAt.atZone(ZoneId.of(timezone.strip())).toInstant();
        } catch (DateTimeException e) {
            log.warn("구간 경로 출발 시각 생략: reason=INVALID_TIMEZONE");
            return null;
        }
        if (departure.isBefore(now.minus(GOOGLE_DEPART_PAST_LIMIT))
                || departure.isAfter(now.plus(GOOGLE_DEPART_FUTURE_LIMIT))) {
            return null;
        }
        return departure;
    }

    /**
     * 구글 응답 -> 공통 결과. 경로는 하나만 요청하므로 첫 경로(가장 추천하는 경로)를 쓴다.
     * - 경로 없음(routes 비어 있음)·시간 없음: 성공 + 미확인
     * - 대중교통 요금은 1인 금액(현지 통화). 자동차 통행료는 요청하지 않아 비운다
     *
     * @param departTimeApplied 출발 시각을 넣어 조회했는지 (대중교통만 true가 될 수 있음)
     */
    static ProviderCall<RouteResult> toGoogleResult(GoogleRoutesResponse response, TravelMode travelMode,
                                                    boolean departTimeApplied) {
        GoogleRoute route = response.routesOrEmpty().isEmpty() ? null : response.routesOrEmpty().get(0);
        Integer minutes = route == null ? null : minutesOfDuration(route.duration());
        if (minutes == null) {
            return ProviderCall.ok(RouteResult.notFound(Source.GOOGLE));
        }
        List<double[]> path = route.polyline() == null ? List.of() : decodePolyline(route.polyline().encodedPolyline());
        boolean transit = travelMode == TravelMode.TRANSIT_WALK;
        GoogleMoney money = transit && route.travelAdvisory() != null ? route.travelAdvisory().transitFare() : null;
        BigDecimal fare = amountOf(money);
        return ProviderCall.ok(new RouteResult(minutes, metersOf(route.distanceMeters()), thin(path),
                transit ? googleTransitSummary(route) : null,
                fare, fare == null ? null : money.currencyCode(), fare == null ? null : FareBasis.PER_PERSON,
                Source.GOOGLE, transit && departTimeApplied));
    }

    /**
     * 구글 대중교통 노선 요약 (카카오와 같은 모양). 예: "지하철 긴자선 → 버스 76 · 환승 1회", 도보만이면 "도보".
     * - 차량 이름은 구글이 준 이름(한국어 요청). 없으면 버스·지하철, 그 밖은 "대중교통"
     * - 노선 이름: 버스는 짧은 이름(번호) 먼저, 그 밖은 긴 이름 먼저
     * - 환승 수 = 탄 횟수 - 1 (구글은 환승 수를 따로 주지 않음)
     */
    static String googleTransitSummary(GoogleRoute route) {
        List<String> rides = new ArrayList<>();
        for (GoogleLeg leg : route.legsOrEmpty()) {
            for (GoogleStep step : leg.stepsOrEmpty()) {
                if (step.transitDetails() == null || step.transitDetails().transitLine() == null) {
                    continue; // 걷는 단계
                }
                GoogleTransitLine line = step.transitDetails().transitLine();
                String label = vehicleLabel(line.vehicle());
                String name = lineName(line);
                rides.add(name == null || name.equals(label) ? label : label + " " + name);
            }
        }
        if (rides.isEmpty()) {
            return "도보";
        }
        return cut(String.join(" → ", rides) + " · 환승 " + (rides.size() - 1) + "회");
    }

    private static String vehicleLabel(GoogleVehicle vehicle) {
        if (vehicle == null) {
            return "대중교통";
        }
        if (vehicle.name() != null && !isBlank(vehicle.name().text())) {
            return vehicle.name().text().strip();
        }
        if (isBus(vehicle)) {
            return "버스";
        }
        return "SUBWAY".equals(vehicle.type()) || "METRO_RAIL".equals(vehicle.type()) ? "지하철" : "대중교통";
    }

    private static String lineName(GoogleTransitLine line) {
        String first = isBus(line.vehicle()) ? line.nameShort() : line.name();
        String second = isBus(line.vehicle()) ? line.name() : line.nameShort();
        if (!isBlank(first)) {
            return first.strip();
        }
        return isBlank(second) ? null : second.strip();
    }

    private static boolean isBus(GoogleVehicle vehicle) {
        return vehicle != null && vehicle.type() != null
                && List.of("BUS", "INTERCITY_BUS", "TROLLEYBUS").contains(vehicle.type());
    }

    // 구글 Money(units + nanos) -> 금액. 통화가 없거나 음수면 null(요금 미확인)
    static BigDecimal amountOf(GoogleMoney money) {
        if (money == null || isBlank(money.currencyCode()) || (isBlank(money.units()) && money.nanos() == null)) {
            return null;
        }
        try {
            BigDecimal units = isBlank(money.units()) ? BigDecimal.ZERO : new BigDecimal(money.units().strip());
            BigDecimal nanos = money.nanos() == null ? BigDecimal.ZERO : BigDecimal.valueOf(money.nanos(), 9);
            BigDecimal amount = units.add(nanos).stripTrailingZeros();
            if (amount.signum() < 0) {
                return null;
            }
            return amount.scale() < 0 ? amount.setScale(0, RoundingMode.UNNECESSARY) : amount;
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    // "165s", "3.5s" -> 분(올림). 값이 없거나 읽을 수 없으면 null
    static Integer minutesOfDuration(String duration) {
        if (duration == null || !duration.endsWith("s")) {
            return null;
        }
        try {
            BigDecimal seconds = new BigDecimal(duration.substring(0, duration.length() - 1).strip());
            if (seconds.signum() < 0) {
                return null;
            }
            return seconds.divide(BigDecimal.valueOf(60), 0, RoundingMode.CEILING).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    /**
     * 구글 인코딩된 경로선(소수 5자리) -> [위도, 경도] 목록. 앞 점과 같은 점은 한 번만.
     * 글자가 중간에 깨져 있으면 읽은 데까지만 돌려준다.
     */
    static List<double[]> decodePolyline(String encoded) {
        List<double[]> path = new ArrayList<>();
        if (encoded == null || encoded.isEmpty()) {
            return path;
        }
        int index = 0;
        int lat = 0;
        int lng = 0;
        int[] value = new int[1];
        while (index < encoded.length()) {
            index = readPolylineValue(encoded, index, value);
            if (index < 0) {
                return path;
            }
            lat += value[0];
            index = readPolylineValue(encoded, index, value);
            if (index < 0) {
                return path;
            }
            lng += value[0];
            addPoint(path, lat / 1e5, lng / 1e5);
        }
        return path;
    }

    // 값 하나를 읽어 value[0]에 넣고 다음 위치를 돌려준다. 깨진 글자면 -1
    private static int readPolylineValue(String encoded, int start, int[] value) {
        int index = start;
        int result = 0;
        int shift = 0;
        int chunk;
        do {
            if (index >= encoded.length() || shift > 30) {
                return -1;
            }
            chunk = encoded.charAt(index++) - 63;
            if (chunk < 0 || chunk > 63) {
                return -1;
            }
            result |= (chunk & 0x1f) << shift;
            shift += 5;
        } while (chunk >= 0x20);
        value[0] = (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
        return index;
    }

    // ===== 공통 =====

    // 실패 종류만 기록하고 원래 예외는 붙이지 않는다(메시지에 좌표·키·응답 본문이 들어갈 수 있음)
    private static <T> ProviderCall<T> failure(String api, RestClientException e) {
        log.warn("구간 경로 조회 실패: api={}, reason={}", api, reason(e));
        boolean limited = e instanceof RestClientResponseException response
                && response.getStatusCode().value() == TOO_MANY_REQUESTS;
        return limited ? ProviderCall.limited() : ProviderCall.failed();
    }

    private static String reason(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return "HTTP_" + response.getStatusCode().value();
        }
        if (e instanceof ResourceAccessException) {
            return "CONNECTION";
        }
        return "UNKNOWN";
    }

    // 노선 요약은 TRANSIT_SUMMARY 칸 길이까지만
    private static String cut(String text) {
        return text.length() > MAX_SUMMARY_LENGTH ? text.substring(0, MAX_SUMMARY_LENGTH) : text;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    // 초 -> 분(올림). 30초 걸리는 구간을 0분으로 만들지 않는다. 값이 없으면 null
    static Integer minutesOf(Integer seconds) {
        if (seconds == null || seconds < 0) {
            return null;
        }
        return (int) Math.ceil(seconds / 60.0);
    }

    static Long metersOf(Integer meters) {
        return meters == null || meters < 0 ? null : meters.longValue();
    }

    // [[x, y], ...] (x = 경도, y = 위도) -> [위도, 경도]로 이어 붙인다. 앞 점과 같은 점은 한 번만
    static void addXyPoints(List<double[]> path, List<List<Double>> points) {
        if (points == null) {
            return;
        }
        for (List<Double> point : points) {
            if (point == null || point.size() < 2 || point.get(0) == null || point.get(1) == null) {
                continue;
            }
            addPoint(path, point.get(1), point.get(0));
        }
    }

    // [x1, y1, x2, y2, ...] (카카오모빌리티 vertexes) -> [위도, 경도]
    static void addFlatXy(List<double[]> path, List<Double> vertexes) {
        if (vertexes == null) {
            return;
        }
        for (int i = 0; i + 1 < vertexes.size(); i += 2) {
            Double x = vertexes.get(i);
            Double y = vertexes.get(i + 1);
            if (x != null && y != null) {
                addPoint(path, y, x);
            }
        }
    }

    private static void addPoint(List<double[]> path, double lat, double lng) {
        if (!path.isEmpty()) {
            double[] last = path.get(path.size() - 1);
            if (last[0] == lat && last[1] == lng) {
                return; // 단계가 바뀌는 곳에서 같은 점이 두 번 오는 경우
            }
        }
        path.add(new double[]{lat, lng});
    }

    // 점이 너무 많으면 고르게 골라 줄인다(처음·끝 점은 꼭 남김)
    static List<double[]> thin(List<double[]> path) {
        if (path.size() <= MAX_PATH_POINTS) {
            return path;
        }
        List<double[]> thinned = new ArrayList<>(MAX_PATH_POINTS);
        double step = (path.size() - 1) / (double) (MAX_PATH_POINTS - 1);
        for (int i = 0; i < MAX_PATH_POINTS - 1; i++) {
            thinned.add(path.get((int) Math.round(i * step)));
        }
        thinned.add(path.get(path.size() - 1));
        return thinned;
    }

    /**
     * 제공자 응답을 공통 모양으로 바꾼 결과. 없는 값은 null (0으로 채우지 않음).
     * 경로 좌표는 [위도, 경도] 순서.
     */
    public record RouteResult(Integer durationMin, Long distanceM, List<double[]> path, String transitSummary,
                              BigDecimal fareAmount, String fareCurrency, FareBasis fareBasis,
                              Source source, boolean departTimeApplied, int apiCalls) {

        /** 외부 호출 1번으로 얻은 결과 (apiCalls = 1). 자동차로 다시 부른 구글 결과만 2 */
        public RouteResult(Integer durationMin, Long distanceM, List<double[]> path, String transitSummary,
                           BigDecimal fareAmount, String fareCurrency, FareBasis fareBasis,
                           Source source, boolean departTimeApplied) {
            this(durationMin, distanceM, path, transitSummary, fareAmount, fareCurrency, fareBasis, source,
                    departTimeApplied, 1);
        }

        /** 정상 응답이지만 경로가 없는 구간(미확인) */
        static RouteResult notFound(Source source) {
            return notFound(source, 1);
        }

        static RouteResult notFound(Source source, int apiCalls) {
            return new RouteResult(null, null, List.of(), null, null, null, null, source, false, apiCalls);
        }
    }

    // ===== 응답 모양 (쓰는 칸만, 카카오 문서 기준) =====

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Path(List<List<Double>> points) {
    }

    /** 대중교통: status, routes[].properties(totalDistance·totalTime(초)·transfers·fare.value), steps[] */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransitResponse(String status, List<TransitRoute> routes) {
        List<TransitRoute> routesOrEmpty() {
            return routes == null ? List.of() : routes;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransitRoute(TransitRouteProperties properties, List<TransitStep> steps) {
        List<TransitStep> stepsOrEmpty() {
            return steps == null ? List.of() : steps;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransitRouteProperties(String type, Integer totalDistance, Integer totalTime, Integer transfers,
                                  TransitFare fare) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransitFare(Integer value) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransitStep(StepProperties properties, Path path) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StepProperties(String type, List<Vehicle> vehicles) {
        List<Vehicle> vehiclesOrEmpty() {
            return vehicles == null ? List.of() : vehicles;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Vehicle(String type, String name) {
    }

    /** 도보: status, route.properties(totalDistance·totalTime(초)), route.legs[].steps[].path */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WalkResponse(String status, WalkRoute route) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WalkRoute(WalkRouteProperties properties, List<WalkLeg> legs) {
        List<WalkLeg> legsOrEmpty() {
            return legs == null ? List.of() : legs;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WalkRouteProperties(Integer totalDistance, Integer totalTime) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WalkLeg(List<WalkStep> steps) {
        List<WalkStep> stepsOrEmpty() {
            return steps == null ? List.of() : steps;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WalkStep(Path path) {
    }

    /** 자동차: routes[].result_code·summary(distance·duration(초)·fare.toll)·sections[].roads[].vertexes */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarResponse(List<CarRoute> routes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarRoute(@JsonProperty("result_code") Integer resultCode, CarSummary summary, List<CarSection> sections) {
        List<CarSection> sectionsOrEmpty() {
            return sections == null ? List.of() : sections;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarSummary(Integer distance, Integer duration, CarFare fare) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarFare(Integer taxi, Integer toll) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarSection(List<CarRoad> roads) {
        List<CarRoad> roadsOrEmpty() {
            return roads == null ? List.of() : roads;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarRoad(List<Double> vertexes) {
    }

    // ===== 구글 응답 모양 (GOOGLE_FIELD_MASK로 요청한 칸만, computeRoutes 문서 기준) =====

    /** 경로가 없으면 routes가 빠지거나 비어 온다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleRoutesResponse(List<GoogleRoute> routes) {
        List<GoogleRoute> routesOrEmpty() {
            return routes == null ? List.of() : routes;
        }
    }

    /** duration "165s", distanceMeters 정수, polyline.encodedPolyline, legs[].steps[], travelAdvisory.transitFare */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleRoute(String duration, Integer distanceMeters, GooglePolyline polyline, List<GoogleLeg> legs,
                              GoogleTravelAdvisory travelAdvisory) {
        List<GoogleLeg> legsOrEmpty() {
            return legs == null ? List.of() : legs;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GooglePolyline(String encodedPolyline) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleLeg(List<GoogleStep> steps) {
        List<GoogleStep> stepsOrEmpty() {
            return steps == null ? List.of() : steps;
        }
    }

    /** 대중교통 단계만 transitDetails가 있다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleStep(GoogleTransitDetails transitDetails) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleTransitDetails(GoogleTransitLine transitLine) {
    }

    /** name 긴 이름(예: 긴자선), nameShort 짧은 이름(보통 번호, 예: 76), vehicle 차량 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleTransitLine(String name, String nameShort, GoogleVehicle vehicle) {
    }

    /** type 예: BUS / SUBWAY / TRAM / HEAVY_RAIL ..., name.text 예: "지하철" */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleVehicle(GoogleText name, String type) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleText(String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleTravelAdvisory(GoogleMoney transitFare) {
    }

    /** google.type.Money: currencyCode, units(정수, JSON에서는 글자로 옴), nanos(10억분의 1) */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoogleMoney(String currencyCode, String units, Integer nanos) {
    }
}
