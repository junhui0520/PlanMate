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
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 경로·이동시간·요금 외부 API 호출 (RTE-02-01). 경로 외부 호출은 이 클래스에서만 한다. 키는 서버에서만 쓴다.
 * - 국내 대중교통: 카카오맵 "대중교통 경로 조회" GET https://dapi.kakao.com/v2/routing/publictraffic
 * - 국내 도보(직선 700m 이하): 카카오맵 "도보 경로 조회" GET https://dapi.kakao.com/v2/routing/walk
 * - 국내 자동차: 카카오모빌리티 "자동차 길찾기" GET https://apis-navi.kakaomobility.com/v1/directions
 * - 해외: 구글 Routes API computeRoutes (3단계, 아직 연결 안 함)
 *
 * 세 카카오 API 모두 카카오디벨로퍼스 앱의 REST API 키로 인증한다(Authorization: KakaoAK {키}).
 * 그래서 장소 검색과 같은 키(planmate.place.kakao-rest-api-key)를 쓴다.
 * 카카오 좌표는 x = 경도, y = 위도. 경로 좌표는 [x, y]로 오고, 이 클래스가 [위도, 경도]로 바꿔 돌려준다.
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

    /** 경로 좌표를 이보다 많이 받으면 고르게 줄여 저장한다(처음·끝 점은 남김) */
    static final int MAX_PATH_POINTS = 1000;
    /** TRANSIT_SUMMARY 칸 길이 (VARCHAR2(500 CHAR)) */
    static final int MAX_SUMMARY_LENGTH = 500;
    static final String KRW = "KRW";

    private static final int TOO_MANY_REQUESTS = 429;

    private final RestClient restClient;
    private final String kakaoApiKey;

    /** 스프링이 쓰는 생성자. 키가 없어도 서버는 켜지고, 그때는 국내 구간을 부르지 않는다('미확인') */
    @Autowired
    public RouteApiClient(@Value("${planmate.place.kakao-rest-api-key:}") String kakaoApiKey) {
        this(defaultRestClientBuilder(), kakaoApiKey);
    }

    /** 테스트용 (MockRestServiceServer.bindTo(builder)로 묶은 builder를 받는다) */
    RouteApiClient(RestClient.Builder restClientBuilder, String kakaoApiKey) {
        this.restClient = restClientBuilder.build();
        this.kakaoApiKey = kakaoApiKey == null ? "" : kakaoApiKey.strip();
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

    /** 이 이동수단·제공자 조합을 부를 키가 있는지. 해외(구글)는 3단계 전이라 false */
    public boolean isConfigured(Provider provider, TravelMode travelMode) {
        return provider == Provider.KAKAO && travelMode != null && !kakaoApiKey.isEmpty();
    }

    /**
     * 구간 하나의 경로 조회.
     *
     * @param departAt 출발 일시(현지, 앞 일정 종료 시각). 해외(구글)만 쓴다. 카카오 세 API는 출발 시각을 받지 않는다
     * @return 성공이면 body가 있다. 경로가 없는 구간도 성공 + RouteResult.durationMin = null
     */
    public ProviderCall<RouteResult> findRoute(Provider provider, TravelMode travelMode,
                                               BigDecimal fromLat, BigDecimal fromLng,
                                               BigDecimal toLat, BigDecimal toLng,
                                               LocalDateTime departAt) {
        if (!isConfigured(provider, travelMode)) {
            log.warn("구간 경로 조회 실패: provider={}, mode={}, reason=NOT_CONFIGURED", provider, travelMode);
            return ProviderCall.failed();
        }
        if (fromLat == null || fromLng == null || toLat == null || toLng == null) {
            return ProviderCall.failed(); // 부르는 쪽에서 걸러 오지만 한 번 더 막는다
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
        return text.length() > MAX_SUMMARY_LENGTH ? text.substring(0, MAX_SUMMARY_LENGTH) : text;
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

    // ===== 공통 =====

    // 실패 종류만 기록하고 원래 예외는 붙이지 않는다(메시지에 좌표·키·응답 본문이 들어갈 수 있음)
    private static ProviderCall<RouteResult> failure(String api, RestClientException e) {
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
                              Source source, boolean departTimeApplied) {

        /** 정상 응답이지만 경로가 없는 구간(미확인) */
        static RouteResult notFound(Source source) {
            return new RouteResult(null, null, List.of(), null, null, null, null, source, false);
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
}
