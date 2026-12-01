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
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import com.planmate.route.repository.RouteSegmentRepository;
import com.planmate.route.service.RouteService.SegmentPlace;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * RTE-02-01 3단계 해외(구글) 구간 (12/01 B와 정한 (가)):
 * 저장하지 않고 화면에 보여 줄 때(getSegmentsForView)·[다시 조회] 때 바로 부른다. ROUTE_SEGMENT 알림 없음.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RouteServiceGoogleTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final LocalDateTime DEPART = LocalDateTime.of(2026, 12, 20, 10, 30);
    private static final String TOKYO = "Asia/Tokyo";
    private static final long WAIT_MS = 2_000L;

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

    @AfterEach
    void tearDown() {
        routeService.destroy();
    }

    @Test
    void 해외_구간은_미리_조회하지_않고_보여_줄_때_바로_불러_저장_알림_없이_돌려준다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willReturn(found());

        // 일정 저장 뒤 요청: 해외는 미리 부르지 않는다
        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(tokyo()));
        verify(routeApiClient, after(300).never()).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
        // 저장된 결과만 보는 getSegments(공개 화면 등)에서는 '미확인'
        assertThat(routeService.getSegments(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);

        RouteSegmentResponse shown = routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo()))
                .getFirst();

        assertThat(shown.status()).isEqualTo(Status.CONFIRMED);
        assertThat(shown.provider()).isEqualTo(Provider.GOOGLE);
        assertThat(shown.travelMode()).isEqualTo(TravelMode.TRANSIT_WALK);
        assertThat(shown.durationMin()).isEqualTo(26);
        assertThat(shown.distanceM()).isEqualTo(7800L);
        assertThat(shown.path()).hasSize(2);
        assertThat(shown.transitSummary()).isEqualTo("지하철 긴자선 · 환승 0회");
        assertThat(shown.fareAmount()).isEqualByComparingTo("380");
        assertThat(shown.fareCurrency()).isEqualTo("JPY");
        assertThat(shown.source()).isEqualTo(Source.GOOGLE);
        assertThat(shown.departTimeApplied()).isTrue();
        assertThat(shown.fetchedAt()).isNotNull();
        // 시간대·출발 시각을 그대로 넘긴다
        verify(routeApiClient).findRoute(eq(Provider.GOOGLE), eq(TravelMode.TRANSIT_WALK), any(), any(), any(), any(),
                eq(DEPART), eq(TOKYO));
        // 저장·알림 없음, 호출 기록은 남긴다
        verify(routeSegmentRepository, never()).save(any());
        verify(syncService, after(300).never()).publishTripChange(any(), any(), any(), any());
        verify(apiCallLogRepository, times(1)).save(any());
    }

    @Test
    void 저장하지_않으므로_보여_줄_때마다_다시_부른다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willReturn(found());

        routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo()));
        routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo()));

        verify(routeApiClient, times(2)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 실패한_구간은_다시_보여_줘도_자동으로_부르지_않고_다시_조회는_바로_부른다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(ProviderCall.<RouteResult>failed(), ProviderCall.<RouteResult>failed(), found());

        assertThat(routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);
        assertThat(routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);
        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());

        // [다시 조회]: 기다렸다가 결과를 바로 돌려준다(경로 확인 중·알림 없음)
        assertThat(routeService.refresh(TRIP_ID, MEMBER_ID, Trip.TravelMode.TRANSIT_WALK, tokyo()).status())
                .isEqualTo(Status.UNKNOWN);
        RouteSegmentResponse retried = routeService.refresh(TRIP_ID, MEMBER_ID, Trip.TravelMode.TRANSIT_WALK, tokyo());

        assertThat(retried.status()).isEqualTo(Status.CONFIRMED);
        assertThat(retried.durationMin()).isEqualTo(26);
        verify(routeApiClient, times(3)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
        verify(tripAccessChecker, times(2)).requireEditor(TRIP_ID, MEMBER_ID);
        verify(syncService, never()).publishTripChange(any(), any(), any(), any());
    }

    @Test
    void 같은_구간을_동시에_보여_달라고_하면_한_번만_부른다() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willAnswer(invocation -> {
            entered.countDown();
            release.await(WAIT_MS, TimeUnit.MILLISECONDS);
            return found();
        });

        CompletableFuture<List<RouteSegmentResponse>> first = CompletableFuture.supplyAsync(
                () -> routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo())));
        assertThat(entered.await(WAIT_MS, TimeUnit.MILLISECONDS)).isTrue();
        CompletableFuture<List<RouteSegmentResponse>> second = CompletableFuture.supplyAsync(
                () -> routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo())));
        Thread.sleep(300); // 두 번째 요청이 조회 중인 구간에 붙을 시간
        release.countDown();

        assertThat(first.get(WAIT_MS, TimeUnit.MILLISECONDS).getFirst().status()).isEqualTo(Status.CONFIRMED);
        assertThat(second.get(WAIT_MS, TimeUnit.MILLISECONDS).getFirst().status()).isEqualTo(Status.CONFIRMED);
        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 구글_키가_없으면_부르지_않고_미확인() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(false);

        assertThat(routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK, List.of(tokyo())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);
        verify(routeApiClient, never()).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 국내_구간은_보여_줄_때도_외부를_부르지_않고_순서를_지킨다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willReturn(found());

        List<RouteSegmentResponse> shown = routeService.getSegmentsForView(Trip.TravelMode.TRANSIT_WALK,
                List.of(seoul(), tokyo()));

        assertThat(shown).extracting(RouteSegmentResponse::fromVisitId).containsExactly(101L, 301L);
        assertThat(shown.get(0).status()).isEqualTo(Status.UNKNOWN); // 국내: 저장된 결과 없음(외부 안 부름)
        assertThat(shown.get(1).status()).isEqualTo(Status.CONFIRMED);
        verify(routeApiClient, after(300).times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
        verify(routeApiClient).findRoute(eq(Provider.GOOGLE), any(), any(), any(), any(), any(), any(), any());
    }

    // 구글이 준 것처럼: 26분, 7.8km, 경로 좌표 2개, 1인 380엔, 출발 시각 반영
    private static ProviderCall<RouteResult> found() {
        return ProviderCall.ok(new RouteResult(26, 7800L,
                List.of(new double[]{35.6586, 139.7454}, new double[]{35.7148, 139.7967}),
                "지하철 긴자선 · 환승 0회", new BigDecimal("380"), "JPY", FareBasis.PER_PERSON, Source.GOOGLE, true));
    }

    // 도쿄 타워 -> 센소지 (약 7.8km, 해외 대중교통)
    private static SegmentRequest tokyo() {
        return new SegmentRequest(301L, 302L,
                new SegmentPlace(PlaceResponse.Provider.GOOGLE, "tokyo-tower", new BigDecimal("35.6586"), new BigDecimal("139.7454")),
                new SegmentPlace(PlaceResponse.Provider.GOOGLE, "sensoji", new BigDecimal("35.7148"), new BigDecimal("139.7967")),
                DEPART, TOKYO);
    }

    // 서울시청 -> 남산서울타워 (약 2km, 국내 대중교통)
    private static SegmentRequest seoul() {
        return new SegmentRequest(101L, 102L,
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "cityhall", new BigDecimal("37.5663"), new BigDecimal("126.9779")),
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "namsan", new BigDecimal("37.5512"), new BigDecimal("126.9882")),
                DEPART);
    }
}
