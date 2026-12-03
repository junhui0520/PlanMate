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
import com.planmate.route.dto.RouteSegmentResponse.UnknownReason;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Source;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 미확인 이유 (RTE-02-01 오류 문구, 12/02 준희님 확인 요청).
 * 한도 초과(RATE_LIMITED) / 경로 없음(NO_ROUTE) / 조회 실패(FAILED)를 응답의 unknownReason으로 나눠 준다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RouteServiceUnknownReasonTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final Duration WAIT = Duration.ofMillis(2_000L);
    private static final Trip.TravelMode MODE = Trip.TravelMode.TRANSIT_WALK;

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
        given(routeApiClient.isConfigured(any(), any())).willReturn(true);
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
    void 국내_한도_초과는_이유가_한도_초과이고_시간표_조회에서도_같다() {
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(ProviderCall.<RouteResult>limited());

        RouteSegmentResponse found = routeService.lookupAndWait(MODE, List.of(seoul()), WAIT).getFirst();

        assertThat(found.status()).isEqualTo(Status.UNKNOWN);
        assertThat(found.unknownReason()).isEqualTo(UnknownReason.RATE_LIMITED);
        // 시간표(getSegments)도 실패 기억으로 같은 이유를 받는다
        RouteSegmentResponse shown = routeService.getSegments(MODE, List.of(seoul())).getFirst();
        assertThat(shown.unknownReason()).isEqualTo(UnknownReason.RATE_LIMITED);
        // 공개 화면(forPublic)에는 [다시 조회]가 없어 한도 초과 이유를 빼고 "이동시간 미확인"으로 보인다 (12/03 D 요청)
        assertThat(shown.forPublic().status()).isEqualTo(Status.UNKNOWN);
        assertThat(shown.forPublic().unknownReason()).isNull();
        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 국내_조회_실패는_이유가_조회_실패() {
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(ProviderCall.<RouteResult>failed());

        assertThat(routeService.lookupAndWait(MODE, List.of(seoul()), WAIT).getFirst().unknownReason())
                .isEqualTo(UnknownReason.FAILED);
        RouteSegmentResponse shown = routeService.getSegments(MODE, List.of(seoul())).getFirst();
        assertThat(shown.unknownReason()).isEqualTo(UnknownReason.FAILED);
        assertThat(shown.forPublic().unknownReason()).isNull();
    }

    @Test
    void 국내_경로_없음은_저장되고_이유가_경로_없음() {
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(notFound(Source.KAKAO));

        RouteSegmentResponse found = routeService.lookupAndWait(MODE, List.of(seoul()), WAIT).getFirst();

        assertThat(found.status()).isEqualTo(Status.UNKNOWN);
        assertThat(found.durationMin()).isNull();
        assertThat(found.unknownReason()).isEqualTo(UnknownReason.NO_ROUTE);
        verify(routeSegmentRepository, times(1)).save(any(RouteSegment.class));
        RouteSegmentResponse shown = routeService.getSegments(MODE, List.of(seoul())).getFirst();
        assertThat(shown.unknownReason()).isEqualTo(UnknownReason.NO_ROUTE);
        // 경로 없음은 공개 화면에도 그대로 넘긴다
        assertThat(shown.forPublic().unknownReason()).isEqualTo(UnknownReason.NO_ROUTE);
    }

    @Test
    void 확인된_구간과_키가_없는_제공자는_이유가_없다() {
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(seoulRoute());

        RouteSegmentResponse found = routeService.lookupAndWait(MODE, List.of(seoul()), WAIT).getFirst();
        assertThat(found.status()).isEqualTo(Status.CONFIRMED);
        assertThat(found.unknownReason()).isNull();

        given(routeApiClient.isConfigured(any(), any())).willReturn(false);
        RouteSegmentResponse noKey = routeService.getSegmentsForView(MODE, List.of(tokyo())).getFirst();
        assertThat(noKey.status()).isEqualTo(Status.UNKNOWN);
        assertThat(noKey.unknownReason()).isNull();
    }

    @Test
    void 해외_한도_초과는_다시_보여_줘도_부르지_않고_같은_이유다() {
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(ProviderCall.<RouteResult>limited());

        assertThat(routeService.getSegmentsForView(MODE, List.of(tokyo())).getFirst().unknownReason())
                .isEqualTo(UnknownReason.RATE_LIMITED);
        assertThat(routeService.getSegmentsForView(MODE, List.of(tokyo())).getFirst().unknownReason())
                .isEqualTo(UnknownReason.RATE_LIMITED);
        verify(routeApiClient, times(1)).findRoute(any(), any(), any(), any(), any(), any(), any(), any());
        // [다시 조회]도 한도 초과면 같은 이유
        assertThat(routeService.refresh(TRIP_ID, MEMBER_ID, MODE, tokyo()).unknownReason())
                .isEqualTo(UnknownReason.RATE_LIMITED);
    }

    @Test
    void 해외_경로_없음은_이유가_경로_없음이고_다시_조회에_성공하면_이유가_사라진다() {
        given(routeApiClient.findRoute(any(), any(), any(), any(), any(), any(), any(), any()))
                .willReturn(notFound(Source.GOOGLE), tokyoRoute());

        assertThat(routeService.getSegmentsForView(MODE, List.of(tokyo())).getFirst().unknownReason())
                .isEqualTo(UnknownReason.NO_ROUTE);
        RouteSegmentResponse retried = routeService.refresh(TRIP_ID, MEMBER_ID, MODE, tokyo());

        assertThat(retried.status()).isEqualTo(Status.CONFIRMED);
        assertThat(retried.unknownReason()).isNull();
    }

    // 카카오가 준 것처럼: 18분, 2.1km
    private static ProviderCall<RouteResult> seoulRoute() {
        return ProviderCall.ok(new RouteResult(18, 2100L, List.of(), "버스 1회", new BigDecimal("1500"), "KRW",
                FareBasis.PER_PERSON, Source.KAKAO, false));
    }

    // 구글이 준 것처럼: 26분, 7.8km
    private static ProviderCall<RouteResult> tokyoRoute() {
        return ProviderCall.ok(new RouteResult(26, 7800L, List.of(), "지하철 긴자선 · 환승 0회", new BigDecimal("380"),
                "JPY", FareBasis.PER_PERSON, Source.GOOGLE, true));
    }

    // 정상 응답인데 경로가 없음 (RouteApiClient가 경로 없음을 돌려주는 모양)
    private static ProviderCall<RouteResult> notFound(Source source) {
        return ProviderCall.ok(new RouteResult(null, null, List.of(), null, null, null, null, source, false));
    }

    // 서울시청 -> 남산서울타워 (국내 대중교통)
    private static SegmentRequest seoul() {
        return new SegmentRequest(101L, 102L,
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "cityhall", new BigDecimal("37.5663"), new BigDecimal("126.9779")),
                new SegmentPlace(PlaceResponse.Provider.KAKAO, "namsan", new BigDecimal("37.5512"), new BigDecimal("126.9882")),
                null, null);
    }

    // 도쿄 타워 -> 센소지 (해외 대중교통)
    private static SegmentRequest tokyo() {
        return new SegmentRequest(301L, 302L,
                new SegmentPlace(PlaceResponse.Provider.GOOGLE, "tokyo-tower", new BigDecimal("35.6586"), new BigDecimal("139.7454")),
                new SegmentPlace(PlaceResponse.Provider.GOOGLE, "sensoji", new BigDecimal("35.7148"), new BigDecimal("139.7967")),
                LocalDateTime.of(2026, 12, 20, 10, 30), "Asia/Tokyo");
    }
}
