package com.planmate.route.service;

import com.planmate.collab.service.SyncService;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.route.client.RouteApiClient;
import com.planmate.route.client.RouteApiClient.RouteResult;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.dto.RouteSegmentResponse.Status;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import com.planmate.route.repository.RouteSegmentRepository;
import com.planmate.route.service.RouteService.SegmentPlace;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * AI 추천의 그날 이동시간 표 조회 (AIT-02-01 -> RTE-02-01 lookupAndWait).
 * 국내는 같은 캐시에 저장하고 재사용, 해외는 바로 불러 저장하지 않는다. 일정에 없는 구간이라 ROUTE_SEGMENT 알림은 없다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RouteServiceLookupTest {

    private static final long WAIT_MS = 2_000L;
    private static final Duration WAIT = Duration.ofMillis(WAIT_MS);
    private static final String TOKYO = "Asia/Tokyo";

    @Mock
    private RouteSegmentRepository routeSegmentRepository;
    @Mock
    private RouteApiClient routeApiClient;
    @Mock
    private ApiCallLogRepository apiCallLogRepository;
    @Mock
    private SyncService syncService;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private JsonMapper jsonMapper;

    @InjectMocks
    private RouteService routeService;

    // 가짜 저장소: 저장한 행을 기억했다가 찾을 때 돌려준다
    private final AtomicReference<RouteSegment> saved = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        given(routeSegmentRepository.save(any(RouteSegment.class))).willAnswer(invocation -> {
            RouteSegment segment = invocation.getArgument(0);
            saved.set(segment);
            return segment;
        });
        given(routeSegmentRepository.findByProviderAndFromPlaceIdAndToPlaceIdAndTravelModeAndDepartHourIsNull(
                any(), any(), any(), any())).willAnswer(invocation -> Optional.ofNullable(saved.get()));
    }

    @AfterEach
    void tearDown() {
        routeService.destroy();
    }

    @Test
    void 국내_구간은_조회해_저장한_뒤_기다렸다가_돌려주고_알림은_보내지_않는다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willReturn(seoulRoute());

        RouteSegmentResponse found = routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK, List.of(seoul()), WAIT)
                .getFirst();

        assertThat(found.status()).isEqualTo(Status.CONFIRMED);
        assertThat(found.durationMin()).isEqualTo(18);
        assertThat(found.source()).isEqualTo(Source.KAKAO);
        verify(routeSegmentRepository, times(1)).save(any(RouteSegment.class));
        verify(syncService, after(300).never()).publishTripChange(any(), any(), any(), any());

        // 저장된 결과는 다시 부르지 않는다 (경로 캐시 재사용)
        assertThat(routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK, List.of(seoul()), WAIT).getFirst()
                .durationMin()).isEqualTo(18);
        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 조회에_실패한_구간은_미확인이고_실패를_기억하는_동안_다시_부르지_않는다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(ProviderCall.<RouteResult>failed());

        assertThat(routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK, List.of(seoul()), WAIT))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);
        assertThat(routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK, List.of(seoul()), WAIT))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);

        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
        verify(syncService, never()).publishTripChange(any(), any(), any(), any());
    }

    @Test
    void 기다릴_시간_안에_끝나지_않으면_경로_확인_중이고_조회는_계속돼_저장된다() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willAnswer(invocation -> {
            release.await(WAIT_MS, TimeUnit.MILLISECONDS);
            return seoulRoute();
        });

        RouteSegmentResponse checking = routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK, List.of(seoul()),
                Duration.ofMillis(200)).getFirst();
        release.countDown();

        assertThat(checking.status()).isEqualTo(Status.CHECKING);
        verify(routeSegmentRepository, timeout(WAIT_MS).times(1)).save(any(RouteSegment.class));
        verify(syncService, after(300).never()).publishTripChange(any(), any(), any(), any());
    }

    @Test
    void 해외_구간은_바로_조회해_돌려주고_저장하지_않는다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willReturn(tokyoRoute());

        RouteSegmentResponse found = routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo()), WAIT)
                .getFirst();

        assertThat(found.status()).isEqualTo(Status.CONFIRMED);
        assertThat(found.durationMin()).isEqualTo(26);
        assertThat(found.provider()).isEqualTo(Provider.GOOGLE);
        // 출발 시각 없이(null) 시간대만 넘긴다
        verify(routeApiClient).findRoute(eq(Provider.GOOGLE), eq(TravelMode.TRANSIT_WALK), any(), any(), any(), any(),
                isNull(), eq(TOKYO));
        verify(routeSegmentRepository, never()).save(any(RouteSegment.class));
        verify(syncService, after(300).never()).publishTripChange(any(), any(), any(), any());
    }

    @Test
    void 조회할_수_없는_구간과_키가_없는_제공자는_부르지_않고_미확인() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(false);
        SegmentRequest address = new SegmentRequest(null, null,
                new SegmentPlace(PlaceResponse.Provider.ADDRESS, null, new BigDecimal("37.5"), new BigDecimal("127.0")),
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "namsan", new BigDecimal("37.5512"), new BigDecimal("126.9882")),
                null, null);

        List<RouteSegmentResponse> found = routeService.lookupAndWait(Trip.TravelMode.TRANSIT_WALK,
                List.of(address, seoul(), tokyo()), WAIT);

        assertThat(found).extracting(RouteSegmentResponse::status)
                .containsExactly(Status.UNKNOWN, Status.UNKNOWN, Status.UNKNOWN);
        verify(routeApiClient, never()).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    // 카카오가 준 것처럼: 18분, 2.1km, 버스 1회, 1인 1,500원
    private static ProviderCall<RouteResult> seoulRoute() {
        return ProviderCall.ok(new RouteResult(18, 2100L, List.of(), "버스 1회", new BigDecimal("1500"), "KRW",
                FareBasis.PER_PERSON, Source.KAKAO, false));
    }

    // 구글이 준 것처럼: 26분, 7.8km
    private static ProviderCall<RouteResult> tokyoRoute() {
        return ProviderCall.ok(new RouteResult(26, 7800L, List.of(), "지하철 긴자선 · 환승 0회", new BigDecimal("380"),
                "JPY", FareBasis.PER_PERSON, Source.GOOGLE, false));
    }

    // 서울시청 -> 남산서울타워 (AI 추천: 방문 항목 ID·출발 시각 없음)
    private static SegmentRequest seoul() {
        return new SegmentRequest(null, null,
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "cityhall", new BigDecimal("37.5663"), new BigDecimal("126.9779")),
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "namsan", new BigDecimal("37.5512"), new BigDecimal("126.9882")),
                null, null);
    }

    // 도쿄 타워 -> 센소지
    private static SegmentRequest tokyo() {
        return new SegmentRequest(null, null,
                new SegmentPlace(PlaceResponse.Provider.GOOGLE, "tokyo-tower", new BigDecimal("35.6586"), new BigDecimal("139.7454")),
                new SegmentPlace(PlaceResponse.Provider.GOOGLE, "sensoji", new BigDecimal("35.7148"), new BigDecimal("139.7967")),
                null, TOKYO);
    }
}
