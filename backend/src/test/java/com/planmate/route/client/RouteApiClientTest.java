package com.planmate.route.client;

import com.planmate.place.client.ProviderCall;
import com.planmate.route.client.RouteApiClient.GoogleMoney;
import com.planmate.route.client.RouteApiClient.RouteResult;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 카카오 대중교통·도보, 카카오모빌리티 자동차, 구글 Routes 경로: 요청 형식·응답 읽기·경로 없음·실패 (가짜 서버, RTE-02-01)
 */
class RouteApiClientTest {

    // 판교역 -> 성남시청 (카카오 문서 예시 좌표). x = 경도, y = 위도
    private static final BigDecimal FROM_LAT = new BigDecimal("37.39477123");
    private static final BigDecimal FROM_LNG = new BigDecimal("127.11119217");
    private static final BigDecimal TO_LAT = new BigDecimal("37.41993056");
    private static final BigDecimal TO_LNG = new BigDecimal("127.12628814");

    // 도쿄 타워 -> 센소지
    private static final BigDecimal TOKYO_TOWER_LAT = new BigDecimal("35.6586");
    private static final BigDecimal TOKYO_TOWER_LNG = new BigDecimal("139.7454");
    private static final BigDecimal SENSOJI_LAT = new BigDecimal("35.7148");
    private static final BigDecimal SENSOJI_LNG = new BigDecimal("139.7967");
    private static final String TOKYO = "Asia/Tokyo";

    private static final String TRANSIT_URL = "https://dapi.kakao.com/v2/routing/publictraffic"
            + "?start_x=127.11119217&start_y=37.39477123&end_x=127.12628814&end_y=37.41993056";
    private static final String WALK_URL = "https://dapi.kakao.com/v2/routing/walk"
            + "?start_x=127.11119217&start_y=37.39477123&end_x=127.12628814&end_y=37.41993056";
    private static final String CAR_URL = "https://apis-navi.kakaomobility.com/v1/directions"
            + "?origin=127.11119217,37.39477123&destination=127.12628814,37.41993056"
            + "&priority=RECOMMEND&alternatives=false&road_details=false&summary=false";
    private static final String GOOGLE_URL = "https://routes.googleapis.com/directions/v2:computeRoutes";
    private static final String GOOGLE_FIELD_MASK = "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline,"
            + "routes.travelAdvisory.transitFare,"
            + "routes.legs.steps.transitDetails.transitLine.name,"
            + "routes.legs.steps.transitDetails.transitLine.nameShort,"
            + "routes.legs.steps.transitDetails.transitLine.vehicle";
    // 구글 문서의 경로선 예시: (38.5, -120.2) -> (40.7, -120.95) -> (43.252, -126.453)
    private static final String GOOGLE_POLYLINE = "_p~iF~ps|U_ulLnnqC_mqNvxq`@";

    private MockRestServiceServer server;
    private RouteApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RouteApiClient(builder, "test-key", "google-key");
    }

    private ProviderCall<RouteResult> find(TravelMode mode) {
        return client.findRoute(Provider.KAKAO, mode, FROM_LAT, FROM_LNG, TO_LAT, TO_LNG, null, null);
    }

    private ProviderCall<RouteResult> findGoogle(TravelMode mode, LocalDateTime departAt, String timezone) {
        return client.findRoute(Provider.GOOGLE, mode, TOKYO_TOWER_LAT, TOKYO_TOWER_LNG, SENSOJI_LAT, SENSOJI_LNG,
                departAt, timezone);
    }

    @Test
    void 키가_있는_제공자만_부른다() {
        assertThat(client.isConfigured(Provider.KAKAO, TravelMode.TRANSIT_WALK)).isTrue();
        assertThat(client.isConfigured(Provider.KAKAO, TravelMode.CAR)).isTrue();
        assertThat(client.isConfigured(Provider.GOOGLE, TravelMode.TRANSIT_WALK)).isTrue();
        assertThat(client.isConfigured(Provider.GOOGLE, null)).isFalse();
        assertThat(new RouteApiClient(RestClient.builder(), "test-key").isConfigured(Provider.GOOGLE, TravelMode.WALK))
                .isFalse();
        assertThat(new RouteApiClient(RestClient.builder(), " ").isConfigured(Provider.KAKAO, TravelMode.WALK))
                .isFalse();
    }

    @Test
    void 대중교통은_가장_빠른_경로를_고르고_요금은_1인_원화() {
        server.expect(requestTo(TRANSIT_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "KakaoAK test-key"))
                .andRespond(withSuccess("""
                        {
                          "status": "OK",
                          "properties": { "total": 2, "bus": 1, "subway": 0, "busAndSubway": 1 },
                          "routes": [
                            {
                              "properties": { "type": "BUS_AND_SUBWAY", "totalDistance": 6100, "totalTime": 2400,
                                              "transfers": 1, "fare": { "value": 1550 } },
                              "steps": []
                            },
                            {
                              "properties": { "type": "BUS", "totalDistance": 5013, "totalTime": 2115,
                                              "transfers": 0, "fare": { "value": 1350 } },
                              "steps": [
                                { "properties": { "guidance": "판교역 정류장까지 도보", "type": "WALKING",
                                                  "distance": 80, "time": 70 },
                                  "path": { "points": [[127.11119217, 37.39477123], [127.11316378, 37.3948816]] } },
                                { "properties": { "guidance": "마을 76 (판교역동편 > 성남시청전면)", "type": "BUS",
                                                  "distance": 4127, "time": 1158,
                                                  "stops": [{ "name": "판교역동편" }],
                                                  "vehicles": [{ "name": "76", "type": "마을" }] },
                                  "path": { "points": [[127.11316378, 37.3948816], [127.12628814, 37.41993056]] } }
                              ]
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = find(TravelMode.TRANSIT_WALK);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        RouteResult result = call.body();
        assertThat(result.durationMin()).isEqualTo(36); // 2115초 -> 35.25분 올림
        assertThat(result.distanceM()).isEqualTo(5013L);
        assertThat(result.fareAmount()).isEqualByComparingTo("1350");
        assertThat(result.fareCurrency()).isEqualTo("KRW");
        assertThat(result.fareBasis()).isEqualTo(FareBasis.PER_PERSON);
        assertThat(result.transitSummary()).isEqualTo("버스 76 · 환승 0회");
        assertThat(result.source()).isEqualTo(Source.KAKAO);
        assertThat(result.departTimeApplied()).isFalse(); // 카카오 대중교통은 출발 시각을 받지 않음 -> (예상)
        // [x, y] -> [위도, 경도], 이어지는 같은 점은 한 번만
        assertThat(result.path()).hasSize(3);
        assertThat(result.path().get(0)).containsExactly(37.39477123, 127.11119217);
        assertThat(result.path().get(2)).containsExactly(37.41993056, 127.12628814);
    }

    @Test
    void 대중교통_결과_없음은_성공이지만_미확인() {
        server.expect(requestTo(TRANSIT_URL))
                .andRespond(withSuccess("{ \"status\": \"NO_RESULTS\" }", MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = find(TravelMode.TRANSIT_WALK);

        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().durationMin()).isNull();
        assertThat(call.body().path()).isEmpty();
        assertThat(call.body().source()).isEqualTo(Source.KAKAO);
    }

    @Test
    void 대중교통_잘못된_요청은_조회_실패() {
        server.expect(requestTo(TRANSIT_URL))
                .andRespond(withSuccess("{ \"status\": \"INVALID_REQUEST\" }", MediaType.APPLICATION_JSON));

        assertThat(find(TravelMode.TRANSIT_WALK).succeeded()).isFalse();
    }

    @Test
    void 도보는_전체_거리_시간과_단계_좌표를_읽는다() {
        server.expect(requestTo(WALK_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "KakaoAK test-key"))
                .andRespond(withSuccess("""
                        {
                          "route": {
                            "properties": { "totalDistance": 4025, "totalTime": 3914 },
                            "legs": [
                              { "properties": { "distance": 4025, "time": 3914 },
                                "steps": [
                                  { "properties": { "distance": 93, "guidance": "판교역 1번 출구까지 역사 내 이동", "time": 84 },
                                    "path": { "points": [[127.11119783, 37.39477573], [127.11119779, 37.39474869]] } },
                                  { "properties": { "distance": 3932, "guidance": "목적지", "time": 3830 },
                                    "path": { "points": [[127.11119779, 37.39474869], [127.1114835, 37.39474572]] } }
                                ] }
                            ]
                          },
                          "status": "OK"
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = find(TravelMode.WALK);

        server.verify();
        RouteResult result = call.body();
        assertThat(result.durationMin()).isEqualTo(66); // 3914초 -> 65.2분 올림
        assertThat(result.distanceM()).isEqualTo(4025L);
        assertThat(result.path()).hasSize(3);
        assertThat(result.path().get(1)).containsExactly(37.39474869, 127.11119779);
        assertThat(result.fareAmount()).isNull();
        assertThat(result.transitSummary()).isNull();
        assertThat(result.source()).isEqualTo(Source.KAKAO);
    }

    @Test
    void 도보_같은_지점은_성공이지만_미확인() {
        server.expect(requestTo(WALK_URL))
                .andRespond(withSuccess("{ \"status\": \"SAME_POINT\" }", MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = find(TravelMode.WALK);

        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().durationMin()).isNull();
    }

    @Test
    void 자동차는_추천_경로_요약과_도로_좌표_통행료는_차_한_대() {
        server.expect(requestTo(CAR_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "KakaoAK test-key"))
                .andRespond(withSuccess("""
                        {
                          "trans_id": "01948280a50d700d945a8ec5c132709d",
                          "routes": [
                            {
                              "result_code": 0,
                              "result_msg": "길찾기 성공",
                              "summary": {
                                "priority": "RECOMMEND",
                                "fare": { "taxi": 22200, "toll": 1300 },
                                "distance": 19032,
                                "duration": 3494
                              },
                              "sections": [
                                { "distance": 10035, "duration": 1880,
                                  "roads": [
                                    { "name": "판교역로241번길", "distance": 186, "duration": 47,
                                      "vertexes": [127.10763122680424, 37.40241072822385, 127.10645821495126, 37.40322184743522] }
                                  ] },
                                { "distance": 8997, "duration": 1614,
                                  "roads": [
                                    { "name": "", "distance": 14, "duration": 3,
                                      "vertexes": [127.10645821495126, 37.40322184743522, 127.10982600539788, 37.39447077471427] }
                                  ] }
                              ]
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = find(TravelMode.CAR);

        server.verify();
        RouteResult result = call.body();
        assertThat(result.durationMin()).isEqualTo(59); // 3494초 -> 58.2분 올림
        assertThat(result.distanceM()).isEqualTo(19032L);
        assertThat(result.fareAmount()).isEqualByComparingTo("1300");
        assertThat(result.fareBasis()).isEqualTo(FareBasis.PER_VEHICLE);
        assertThat(result.fareCurrency()).isEqualTo("KRW");
        assertThat(result.source()).isEqualTo(Source.KAKAO_MOBILITY);
        assertThat(result.path()).hasSize(3); // 구간이 바뀌는 곳의 같은 점은 한 번만
        assertThat(result.path().get(0)).containsExactly(37.40241072822385, 127.10763122680424);
    }

    @Test
    void 자동차_길찾기_실패_코드는_성공이지만_미확인() {
        server.expect(requestTo(CAR_URL))
                .andRespond(withSuccess("""
                        { "trans_id": "x", "routes": [ { "result_code": 104, "result_msg": "출발지와 도착지가 5 m 이내로 설정된 경우 경로를 탐색할 수 없음" } ] }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = find(TravelMode.CAR);

        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().durationMin()).isNull();
        assertThat(call.body().source()).isEqualTo(Source.KAKAO_MOBILITY);
    }

    @Test
    void 호출_한도_초과와_서버_오류를_나눈다() {
        server.expect(requestTo(TRANSIT_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(WALK_URL)).andRespond(withServerError());

        ProviderCall<RouteResult> limited = find(TravelMode.TRANSIT_WALK);
        ProviderCall<RouteResult> failed = find(TravelMode.WALK);

        assertThat(limited.succeeded()).isFalse();
        assertThat(limited.rateLimited()).isTrue();
        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.rateLimited()).isFalse();
    }

    @Test
    void 키가_없으면_부르지_않는다() {
        RouteApiClient noKey = new RouteApiClient(RestClient.builder(), "");

        ProviderCall<RouteResult> call = noKey.findRoute(Provider.KAKAO, TravelMode.CAR,
                FROM_LAT, FROM_LNG, TO_LAT, TO_LNG, null, null);
        ProviderCall<RouteResult> google = noKey.findRoute(Provider.GOOGLE, TravelMode.CAR,
                TOKYO_TOWER_LAT, TOKYO_TOWER_LNG, SENSOJI_LAT, SENSOJI_LNG, null, null);

        assertThat(call.succeeded()).isFalse();
        assertThat(google.succeeded()).isFalse();
    }

    @Test
    void 초는_분으로_올림하고_좌표가_너무_많으면_줄인다() {
        assertThat(RouteApiClient.minutesOf(30)).isEqualTo(1);
        assertThat(RouteApiClient.minutesOf(60)).isEqualTo(1);
        assertThat(RouteApiClient.minutesOf(61)).isEqualTo(2);
        assertThat(RouteApiClient.minutesOf(null)).isNull();

        List<double[]> many = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            many.add(new double[]{37.0 + i * 0.0001, 127.0});
        }
        List<double[]> thinned = RouteApiClient.thin(many);
        assertThat(thinned).hasSize(RouteApiClient.MAX_PATH_POINTS);
        assertThat(thinned.get(0)).isSameAs(many.get(0));
        assertThat(thinned.get(thinned.size() - 1)).isSameAs(many.get(4999));
    }

    // ===== 구글 Routes (해외) =====

    @Test
    void 구글_대중교통은_현지_출발_시각을_UTC로_넣고_노선_요약과_1인_요금을_읽는다() {
        // 테스트 날짜와 상관없이 구글이 받는 범위(100일 안)에 들도록 사흘 뒤 오전 10:30(도쿄)
        LocalDateTime departAt = LocalDateTime.now(ZoneId.of(TOKYO)).plusDays(3)
                .withHour(10).withMinute(30).withSecond(0).withNano(0);
        String departureTime = departAt.atZone(ZoneId.of(TOKYO)).toInstant().toString();
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Goog-Api-Key", "google-key"))
                .andExpect(header("X-Goog-FieldMask", GOOGLE_FIELD_MASK))
                .andExpect(jsonPath("$.origin.location.latLng.latitude").value(35.6586))
                .andExpect(jsonPath("$.origin.location.latLng.longitude").value(139.7454))
                .andExpect(jsonPath("$.destination.location.latLng.latitude").value(35.7148))
                .andExpect(jsonPath("$.destination.location.latLng.longitude").value(139.7967))
                .andExpect(jsonPath("$.travelMode").value("TRANSIT"))
                .andExpect(jsonPath("$.languageCode").value("ko"))
                .andExpect(jsonPath("$.departureTime").value(departureTime))
                .andExpect(jsonPath("$.routingPreference").doesNotExist())
                .andExpect(jsonPath("$.extraComputations").doesNotExist())
                .andRespond(withSuccess("""
                        {
                          "routes": [
                            {
                              "distanceMeters": 7800,
                              "duration": "1530s",
                              "polyline": { "encodedPolyline": "_p~iF~ps|U_ulLnnqC_mqNvxq`@" },
                              "legs": [
                                { "steps": [
                                  {},
                                  { "transitDetails": { "transitLine": {
                                      "name": "긴자선", "nameShort": "G",
                                      "vehicle": { "name": { "text": "지하철" }, "type": "SUBWAY" } } } },
                                  {},
                                  { "transitDetails": { "transitLine": {
                                      "name": "도쿄 순환", "nameShort": "01",
                                      "vehicle": { "name": { "text": "버스" }, "type": "BUS" } } } }
                                ] }
                              ],
                              "travelAdvisory": { "transitFare": { "currencyCode": "JPY", "units": "380" } }
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = findGoogle(TravelMode.TRANSIT_WALK, departAt, TOKYO);

        server.verify();
        RouteResult result = call.body();
        assertThat(result.durationMin()).isEqualTo(26); // 1530초 -> 25.5분 올림
        assertThat(result.distanceM()).isEqualTo(7800L);
        assertThat(result.transitSummary()).isEqualTo("지하철 긴자선 → 버스 01 · 환승 1회");
        assertThat(result.fareAmount()).isEqualByComparingTo("380");
        assertThat(result.fareCurrency()).isEqualTo("JPY");
        assertThat(result.fareBasis()).isEqualTo(FareBasis.PER_PERSON);
        assertThat(result.source()).isEqualTo(Source.GOOGLE);
        assertThat(result.departTimeApplied()).isTrue(); // 출발 시각을 넣어 조회 -> '(예상)' 아님
        assertThat(result.path()).hasSize(3);
        assertThat(result.path().get(0)).containsExactly(38.5, -120.2);
        assertThat(result.path().get(2)).containsExactly(43.252, -126.453);
    }

    @Test
    void 구글_자동차는_출발_시각_없이_부르고_통행료는_요청하지_않는다() {
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.travelMode").value("DRIVE"))
                .andExpect(jsonPath("$.departureTime").doesNotExist())
                .andExpect(jsonPath("$.routingPreference").doesNotExist())
                .andExpect(jsonPath("$.extraComputations").doesNotExist())
                .andRespond(withSuccess("""
                        { "routes": [ { "distanceMeters": 9100, "duration": "1201s",
                                        "polyline": { "encodedPolyline": "_p~iF~ps|U" } } ] }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = findGoogle(TravelMode.CAR, LocalDateTime.now().plusDays(3), TOKYO);

        server.verify();
        RouteResult result = call.body();
        assertThat(result.durationMin()).isEqualTo(21); // 1201초 -> 20.02분 올림
        assertThat(result.fareAmount()).isNull(); // 통행료 미확인
        assertThat(result.fareBasis()).isNull();
        assertThat(result.transitSummary()).isNull();
        assertThat(result.departTimeApplied()).isFalse();
        assertThat(result.path()).hasSize(1);
    }

    @Test
    void 구글_도보는_WALK로_부른다() {
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(jsonPath("$.travelMode").value("WALK"))
                .andExpect(jsonPath("$.departureTime").doesNotExist())
                .andRespond(withSuccess("""
                        { "routes": [ { "distanceMeters": 640, "duration": "500s" } ] }
                        """, MediaType.APPLICATION_JSON));

        RouteResult result = findGoogle(TravelMode.WALK, null, TOKYO).body();

        server.verify();
        assertThat(result.durationMin()).isEqualTo(9);
        assertThat(result.distanceM()).isEqualTo(640L);
        assertThat(result.path()).isEmpty();
        assertThat(result.source()).isEqualTo(Source.GOOGLE);
    }

    @Test
    void 구글_경로가_없으면_성공이지만_미확인() {
        // 자동차·도보는 다시 부르지 않는다 (대중교통은 '구글_대중교통_경로가_없으면' 테스트)
        server.expect(requestTo(GOOGLE_URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = findGoogle(TravelMode.WALK, null, null);

        server.verify();

        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().durationMin()).isNull();
        assertThat(call.body().path()).isEmpty();
        assertThat(call.body().source()).isEqualTo(Source.GOOGLE);
    }

    // 일본처럼 대중교통 정보가 없는 곳: TRANSIT으로 물으면 걷는 단계만 온다(12/07 후쿠오카에서 확인)
    private static final String GOOGLE_WALK_ONLY = """
            { "routes": [ { "distanceMeters": 2150, "duration": "2129s",
                            "polyline": { "encodedPolyline": "_p~iF~ps|U" },
                            "legs": [ { "steps": [ {}, {}, {} ] } ] } ] }
            """;

    @Test
    void 구글_대중교통이_걷기만_오면_자동차로_다시_불러_예상으로_쓴다() {
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(jsonPath("$.travelMode").value("TRANSIT"))
                .andRespond(withSuccess(GOOGLE_WALK_ONLY, MediaType.APPLICATION_JSON));
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(jsonPath("$.travelMode").value("DRIVE"))
                .andExpect(jsonPath("$.departureTime").doesNotExist())
                .andRespond(withSuccess("""
                        { "routes": [ { "distanceMeters": 2600, "duration": "541s",
                                        "polyline": { "encodedPolyline": "_p~iF~ps|U_ulLnnqC_mqNvxq`@" } } ] }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = findGoogle(TravelMode.TRANSIT_WALK, null, TOKYO);

        server.verify();
        RouteResult result = call.body();
        assertThat(result.durationMin()).isEqualTo(10); // 걷기 2129초(36분)가 아니라 자동차 541초 -> 10분
        assertThat(result.distanceM()).isEqualTo(2600L);
        assertThat(result.path()).hasSize(3); // 자동차 경로선
        assertThat(result.transitSummary()).isEqualTo(RouteApiClient.CAR_ESTIMATE_SUMMARY);
        assertThat(result.fareAmount()).isNull(); // 요금 미확인
        assertThat(result.fareBasis()).isNull();
        assertThat(result.departTimeApplied()).isFalse(); // 화면 '(예상)'
        assertThat(result.source()).isEqualTo(Source.GOOGLE);
        assertThat(result.apiCalls()).isEqualTo(2);
    }

    @Test
    void 구글_대중교통_경로가_없으면_자동차로_다시_불러_예상으로_쓴다() {
        // 먼 거리(예: 후쿠오카 -> 유후인)는 대중교통으로 물으면 빈 응답이 온다(12/07 확인)
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(jsonPath("$.travelMode").value("TRANSIT"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(GOOGLE_URL))
                .andExpect(jsonPath("$.travelMode").value("DRIVE"))
                .andRespond(withSuccess("""
                        { "routes": [ { "distanceMeters": 121000, "duration": "6300s" } ] }
                        """, MediaType.APPLICATION_JSON));

        RouteResult result = findGoogle(TravelMode.TRANSIT_WALK, null, TOKYO).body();

        server.verify();
        assertThat(result.durationMin()).isEqualTo(105); // 6300초 = 105분
        assertThat(result.transitSummary()).isEqualTo(RouteApiClient.CAR_ESTIMATE_SUMMARY);
        assertThat(result.departTimeApplied()).isFalse();
        assertThat(result.apiCalls()).isEqualTo(2);
    }

    @Test
    void 구글_대중교통이_걷기만_오고_자동차_경로도_없으면_미확인() {
        server.expect(requestTo(GOOGLE_URL)).andRespond(withSuccess(GOOGLE_WALK_ONLY, MediaType.APPLICATION_JSON));
        server.expect(requestTo(GOOGLE_URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        ProviderCall<RouteResult> call = findGoogle(TravelMode.TRANSIT_WALK, null, TOKYO);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().durationMin()).isNull();
        assertThat(call.body().apiCalls()).isEqualTo(2);
    }

    @Test
    void 구글_대중교통이_걷기만_오고_자동차_호출이_한도_초과면_한도_초과() {
        server.expect(requestTo(GOOGLE_URL)).andRespond(withSuccess(GOOGLE_WALK_ONLY, MediaType.APPLICATION_JSON));
        server.expect(requestTo(GOOGLE_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        ProviderCall<RouteResult> call = findGoogle(TravelMode.TRANSIT_WALK, null, TOKYO);

        server.verify();
        assertThat(call.succeeded()).isFalse();
        assertThat(call.rateLimited()).isTrue();
    }

    @Test
    void 걷기만_온_경로인지_가린다() {
        RouteApiClient.GoogleStep walk = new RouteApiClient.GoogleStep(null);
        RouteApiClient.GoogleStep ride = new RouteApiClient.GoogleStep(new RouteApiClient.GoogleTransitDetails(
                new RouteApiClient.GoogleTransitLine("공항선", "K", null)));
        assertThat(RouteApiClient.isWalkOnly(googleRoute("600s", List.of(walk, walk)))).isTrue();
        assertThat(RouteApiClient.isWalkOnly(googleRoute("600s", List.of(walk, ride, walk)))).isFalse();
        assertThat(RouteApiClient.isWalkOnly(googleRoute(null, List.of(walk)))).isFalse(); // 시간 없음 = 경로 없음 처리
        assertThat(RouteApiClient.isWalkOnly(new RouteApiClient.GoogleRoutesResponse(null))).isFalse();

        // 대중교통 경로를 못 받음 = 경로 없음 또는 걷기만
        assertThat(RouteApiClient.noTransitRoute(new RouteApiClient.GoogleRoutesResponse(null))).isTrue();
        assertThat(RouteApiClient.noTransitRoute(googleRoute(null, List.of(walk)))).isTrue();
        assertThat(RouteApiClient.noTransitRoute(googleRoute("600s", List.of(walk, walk)))).isTrue();
        assertThat(RouteApiClient.noTransitRoute(googleRoute("600s", List.of(walk, ride, walk)))).isFalse();
    }

    private static RouteApiClient.GoogleRoutesResponse googleRoute(String duration, List<RouteApiClient.GoogleStep> steps) {
        return new RouteApiClient.GoogleRoutesResponse(List.of(new RouteApiClient.GoogleRoute(duration, 1000, null,
                List.of(new RouteApiClient.GoogleLeg(steps)), null)));
    }

    @Test
    void 구글_호출_한도_초과와_권한_오류를_나눈다() {
        server.expect(requestTo(GOOGLE_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(GOOGLE_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN)); // 예: Routes API를 켜지 않음

        ProviderCall<RouteResult> limited = findGoogle(TravelMode.CAR, null, null);
        ProviderCall<RouteResult> failed = findGoogle(TravelMode.CAR, null, null);

        assertThat(limited.rateLimited()).isTrue();
        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.rateLimited()).isFalse();
    }

    @Test
    void 구글_출발_시각은_대중교통이고_시간대를_알고_7일_전에서_100일_뒤_사이일_때만_넣는다() {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        LocalDateTime depart = LocalDateTime.of(2026, 12, 20, 10, 30);

        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK, depart, TOKYO, now))
                .isEqualTo(Instant.parse("2026-12-20T01:30:00Z")); // 도쿄 10:30 = UTC 01:30
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.CAR, depart, TOKYO, now)).isNull();
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.WALK, depart, TOKYO, now)).isNull();
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK, depart, null, now)).isNull();
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK, depart, "Not/AZone", now)).isNull();
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK, null, TOKYO, now)).isNull();
        // 100일 넘게 뒤, 7일 넘게 전
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK,
                LocalDateTime.of(2027, 4, 1, 10, 0), TOKYO, now)).isNull();
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK,
                LocalDateTime.of(2026, 11, 20, 10, 0), TOKYO, now)).isNull();
        // 사흘 전(지난 여행 마지막 날 등)은 대중교통이라 넣는다
        assertThat(RouteApiClient.googleDepartureTime(TravelMode.TRANSIT_WALK,
                LocalDateTime.of(2026, 11, 28, 10, 0), TOKYO, now)).isEqualTo(Instant.parse("2026-11-28T01:00:00Z"));
    }

    @Test
    void 구글_시간_요금_경로선_글자를_읽는다() {
        assertThat(RouteApiClient.minutesOfDuration("165s")).isEqualTo(3);
        assertThat(RouteApiClient.minutesOfDuration("3.5s")).isEqualTo(1);
        assertThat(RouteApiClient.minutesOfDuration("0s")).isEqualTo(0); // 0분은 RouteService가 미확인으로 바꾼다
        assertThat(RouteApiClient.minutesOfDuration("abc")).isNull();
        assertThat(RouteApiClient.minutesOfDuration(null)).isNull();

        assertThat(RouteApiClient.amountOf(new GoogleMoney("USD", "2", 750_000_000))).isEqualByComparingTo("2.75");
        assertThat(RouteApiClient.amountOf(new GoogleMoney("JPY", "380", null))).isEqualByComparingTo("380");
        assertThat(RouteApiClient.amountOf(new GoogleMoney(null, "380", null))).isNull();
        assertThat(RouteApiClient.amountOf(new GoogleMoney("JPY", "-1", null))).isNull();
        assertThat(RouteApiClient.amountOf(null)).isNull();

        assertThat(RouteApiClient.decodePolyline(GOOGLE_POLYLINE)).hasSize(3);
        assertThat(RouteApiClient.decodePolyline("_p~iF~ps|U_ulL")).hasSize(1); // 중간에 끊긴 글자는 읽은 데까지
        assertThat(RouteApiClient.decodePolyline(null)).isEmpty();
    }
}
