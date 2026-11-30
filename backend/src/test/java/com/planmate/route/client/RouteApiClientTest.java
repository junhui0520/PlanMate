package com.planmate.route.client;

import com.planmate.place.client.ProviderCall;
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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 카카오 대중교통·도보, 카카오모빌리티 자동차 경로: 요청 형식·응답 읽기·경로 없음·실패 (가짜 서버, RTE-02-01) */
class RouteApiClientTest {

    // 판교역 -> 성남시청 (카카오 문서 예시 좌표). x = 경도, y = 위도
    private static final BigDecimal FROM_LAT = new BigDecimal("37.39477123");
    private static final BigDecimal FROM_LNG = new BigDecimal("127.11119217");
    private static final BigDecimal TO_LAT = new BigDecimal("37.41993056");
    private static final BigDecimal TO_LNG = new BigDecimal("127.12628814");

    private static final String TRANSIT_URL = "https://dapi.kakao.com/v2/routing/publictraffic"
            + "?start_x=127.11119217&start_y=37.39477123&end_x=127.12628814&end_y=37.41993056";
    private static final String WALK_URL = "https://dapi.kakao.com/v2/routing/walk"
            + "?start_x=127.11119217&start_y=37.39477123&end_x=127.12628814&end_y=37.41993056";
    private static final String CAR_URL = "https://apis-navi.kakaomobility.com/v1/directions"
            + "?origin=127.11119217,37.39477123&destination=127.12628814,37.41993056"
            + "&priority=RECOMMEND&alternatives=false&road_details=false&summary=false";

    private MockRestServiceServer server;
    private RouteApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RouteApiClient(builder, "test-key");
    }

    private ProviderCall<RouteResult> find(TravelMode mode) {
        return client.findRoute(Provider.KAKAO, mode, FROM_LAT, FROM_LNG, TO_LAT, TO_LNG, null);
    }

    @Test
    void 키가_있으면_국내만_부르고_해외는_아직_부르지_않는다() {
        assertThat(client.isConfigured(Provider.KAKAO, TravelMode.TRANSIT_WALK)).isTrue();
        assertThat(client.isConfigured(Provider.KAKAO, TravelMode.CAR)).isTrue();
        assertThat(client.isConfigured(Provider.GOOGLE, TravelMode.TRANSIT_WALK)).isFalse();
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
                FROM_LAT, FROM_LNG, TO_LAT, TO_LNG, null);

        assertThat(call.succeeded()).isFalse();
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
}
