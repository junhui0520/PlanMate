package com.planmate.route.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.route.client.RouteApiClient;
import com.planmate.route.client.RouteApiClient.RouteResult;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.dto.RouteSegmentResponse.Status;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
 * RTE-02-01 조회 시작·알림 (12/01): 화면이 ROUTE_SEGMENT를 받을 때마다 시간표를 다시 받아도 끝없이 돌지 않는지.
 * 트랜잭션 밖에서 부르므로 requestSegments는 바로 시작하고, 외부 호출은 따로(가상 스레드) 돈다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RouteServiceRequestTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final Long FROM_VISIT_ID = 301L;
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
    void 키가_없는_제공자는_조회_중으로_두지_않고_알림도_없다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(false);

        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(segment()));

        assertThat(routeService.getSegments(Trip.TravelMode.TRANSIT_WALK, List.of(segment())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);
        verify(syncService, after(300).never()).publishTripChange(any(), any(), any(), any());
        verify(routeApiClient, never()).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 조회에_실패한_구간은_다시_받아도_자동으로_다시_부르지_않고_다시_조회만_부른다() {
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(ProviderCall.<RouteResult>failed());

        // 처음 조회 -> 실패 -> 알림 1번
        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(segment()));
        verify(syncService, timeout(WAIT_MS).times(1))
                .publishTripChange(eq(TRIP_ID), eq(ChangeType.ROUTE_SEGMENT), eq(List.of(FROM_VISIT_ID)), isNull());

        // 알림을 받은 화면이 시간표를 다시 받음 -> 실패를 기억해 외부를 다시 부르지 않음, 알림도 더 없음
        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(segment()));
        assertThat(routeService.getSegments(Trip.TravelMode.TRANSIT_WALK, List.of(segment())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.UNKNOWN);
        verify(routeApiClient, after(300).times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
        verify(syncService, times(1)).publishTripChange(any(), any(), any(), any());

        // [다시 조회]는 실패 기억과 상관없이 바로 다시 부른다
        routeService.refresh(TRIP_ID, MEMBER_ID, Trip.TravelMode.TRANSIT_WALK, segment());
        verify(routeApiClient, timeout(WAIT_MS).times(2)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 조회_중에_여러_번_요청해도_외부_호출과_알림은_한_번이다() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any())).willAnswer(invocation -> {
            release.await(WAIT_MS, TimeUnit.MILLISECONDS); // 끝나기 전에 시간표를 여러 번 다시 받는 상황
            return ProviderCall.<RouteResult>failed();
        });

        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(segment()));
        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(segment()));
        routeService.requestSegments(TRIP_ID, Trip.TravelMode.TRANSIT_WALK, List.of(segment()));
        assertThat(routeService.getSegments(Trip.TravelMode.TRANSIT_WALK, List.of(segment())))
                .singleElement().extracting(RouteSegmentResponse::status).isEqualTo(Status.CHECKING);
        release.countDown();

        verify(syncService, timeout(WAIT_MS).times(1)).publishTripChange(any(), any(), any(), any());
        verify(syncService, after(300).times(1)).publishTripChange(any(), any(), any(), any());
        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    // 서울시청 -> 남산서울타워 (약 2km, 국내 대중교통)
    private static SegmentRequest segment() {
        return new SegmentRequest(FROM_VISIT_ID, 302L,
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "cityhall", new BigDecimal("37.5663"), new BigDecimal("126.9779")),
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "namsan", new BigDecimal("37.5512"), new BigDecimal("126.9882")),
                LocalDateTime.of(2026, 12, 20, 11, 30));
    }
}
