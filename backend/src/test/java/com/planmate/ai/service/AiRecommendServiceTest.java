package com.planmate.ai.service;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiConditionRequest.Density;
import com.planmate.ai.dto.AiConditionRequest.PlaceInput;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiPlanResponse.PlannedVisit;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.participant.entity.TripMember;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.dto.RouteSegmentResponse.Status;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.service.RouteService;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.dto.TimetableResponse.VisitItem;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.service.CandidateService;
import com.planmate.schedule.service.ScheduleService;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** AIT-02-01·02-02 공동 후보로 일정 짜기 연결 (B 후보·시간표 읽기, 실제 이동시간 조회, 추천안 만들기) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiRecommendServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 21); // 월
    private static final LocalDate DAY2 = LocalDate.of(2026, 12, 22); // 화
    private static final int ROUTE_MINUTES = 12;

    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private TripService tripService;
    @Mock
    private CandidateService candidateService;
    @Mock
    private ScheduleService scheduleService;
    @Mock
    private PlaceDetailService placeDetailService;
    @Mock
    private RouteService routeService;
    @Mock
    private AiOrderService aiOrderService; // 기본: AI 키 없음(isEnabled false) -> 서버 기준 순서

    private AiRecommendService service;
    private boolean routeFails;

    @BeforeEach
    void setUp() {
        service = new AiRecommendService(tripAccessChecker, tripService, candidateService, scheduleService,
                placeDetailService, routeService, new AiConditionService(), aiOrderService);
        given(tripService.getDetail(TRIP_ID, MEMBER_ID)).willReturn(trip());
        given(scheduleService.readStored(TRIP_ID)).willReturn(timetable(List.of(), List.of()));
        // 권장 체류시간 기준값: 관광명소 180 / 식당 90 / 카페 60 / 모르면 60
        given(placeDetailService.getDefaultStayMinutes(nullable(Category.class))).willAnswer(invocation -> {
            Category category = invocation.getArgument(0);
            if (category == Category.ATTRACTION) {
                return 180;
            }
            return category == Category.FOOD ? 90 : 60;
        });
        // 경로 조회: 모든 구간 12분 확인 (routeFails면 모두 미확인)
        given(routeService.lookupAndWait(any(), anyList(), any())).willAnswer(invocation -> {
            List<SegmentRequest> segments = invocation.getArgument(1);
            List<RouteSegmentResponse> result = new ArrayList<>();
            for (SegmentRequest segment : segments) {
                result.add(route(segment, routeFails));
            }
            return result;
        });
    }

    @Test
    void AI_키가_있으면_AI가_정한_하루_순서와_추천_이유를_쓴다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.ATTRACTION, false),
                candidate(2, 1, Category.FOOD, false),
                candidate(3, 2, Category.CAFE, false)));
        // AI 흉내: 그날 장소를 보낸 순서의 반대로, 이유는 "n일차 이유"
        List<AiPlan.DayRequest> asked = new ArrayList<>();
        given(aiOrderService.isEnabled()).willReturn(true);
        given(aiOrderService.advisor(any())).willReturn((days, lookup) -> {
            asked.addAll(days);
            Map<Integer, AiPlan.DayAdvice> advice = new HashMap<>();
            for (AiPlan.DayRequest day : days) {
                List<Integer> order = new ArrayList<>();
                for (int i = day.stops().size() - 1; i >= 0; i--) {
                    order.add(i);
                }
                advice.put(day.dayNo(), new AiPlan.DayAdvice(order, day.dayNo() + "일차 이유"));
            }
            return advice;
        });

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        assertThat(asked).isNotEmpty();
        for (AiPlan.DayRequest day : asked) {
            AiPlanResponse.Day planned = plan.days().get(day.dayNo() - 1);
            List<Long> expected = new ArrayList<>();
            for (int i = day.stops().size() - 1; i >= 0; i--) {
                expected.add(day.stops().get(i).candidateId());
            }
            assertThat(planned.visits()).extracting(visit -> visit.place().candidateId())
                    .containsExactlyElementsOf(expected);
            assertThat(planned.reason()).isEqualTo(day.dayNo() + "일차 이유");
        }
        // 서버 기준 순서의 총 이동시간도 함께 준다 (모든 구간 12분이라 순서와 상관없이 같다)
        assertThat(plan.travelTotal().serverOrderMinutes()).isEqualTo(plan.travelTotal().recommendedOrderMinutes());
    }

    @Test
    void AI에게는_도시_이름과_장소_이름만_보낼_재료로_넘긴다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.ATTRACTION, false)));
        given(aiOrderService.isEnabled()).willReturn(true);
        given(aiOrderService.advisor(any())).willReturn((days, lookup) -> Map.of());

        service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        ArgumentCaptor<AiOrderService.Context> captor = ArgumentCaptor.forClass(AiOrderService.Context.class);
        verify(aiOrderService).advisor(captor.capture());
        AiOrderService.Context context = captor.getValue();
        assertThat(context.city()).isEqualTo("서울");
        assertThat(context.endpointNames()).containsEntry("KAKAO:HOTEL", "숙소");
        assertThat(context.labels().apply(1L)).isEqualTo(new AiOrderService.Label("장소1", "ATTRACTION"));
    }

    @Test
    void AI_키가_없으면_AI를_부르지_않고_추천_이유가_없다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.ATTRACTION, false)));

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        verify(aiOrderService, never()).advisor(any());
        assertThat(plan.days()).extracting(AiPlanResponse.Day::reason).containsOnlyNulls();
    }

    @Test
    void AI_호출이_실패하면_그_원인의_오류가_그대로_나간다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.ATTRACTION, false)));
        given(aiOrderService.isEnabled()).willReturn(true);
        given(aiOrderService.advisor(any())).willReturn((days, lookup) -> {
            throw new BusinessException(ErrorCode.AI_TIMEOUT);
        });

        assertThatThrownBy(() -> service.recommend(TRIP_ID, MEMBER_ID, condition(lodging())))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_TIMEOUT);
    }

    @Test
    void 조회_참여자는_추천받을_수_없다() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED))
                .given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID);

        assertThatThrownBy(() -> service.recommend(TRIP_ID, MEMBER_ID, condition(null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.EDIT_PERMISSION_DENIED);
        verify(candidateService, never()).getCandidates(any(), any());
    }

    @Test
    void 조건이_틀리면_후보를_읽기_전에_입력값_오류() {
        AiConditionRequest wrong = new AiConditionRequest(Trip.TravelMode.TRANSIT_WALK, Density.NORMAL,
                "22:00", "09:00", null, null, null, null, null);

        assertThatThrownBy(() -> service.recommend(TRIP_ID, MEMBER_ID, wrong))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        verify(candidateService, never()).getCandidates(any(), any());
    }

    @Test
    void 공동_후보가_없으면_후보를_먼저_추가하라고_안내한다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of());

        assertThatThrownBy(() -> service.recommend(TRIP_ID, MEMBER_ID, condition(null)))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_NO_CANDIDATES);
        verify(routeService, never()).lookupAndWait(any(), anyList(), any());
    }

    @Test
    void 여행_자료를_읽다가_예상하지_못한_오류가_나면_추천_준비_실패() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(candidate(1, 0, Category.CAFE, false)));
        given(scheduleService.readStored(TRIP_ID)).willThrow(new IllegalStateException("DB 오류"));

        assertThatThrownBy(() -> service.recommend(TRIP_ID, MEMBER_ID, condition(null)))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_PREPARE_FAILED);
    }

    @Test
    void 공동_후보로_추천안을_만든다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(3, 2, Category.CAFE, false),
                candidate(2, 1, Category.FOOD, false),
                candidate(1, 0, Category.ATTRACTION, true)));

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        assertThat(plan.days()).extracting(AiPlanResponse.Day::date).containsExactly(DAY1, DAY2);
        List<PlannedVisit> visits = allVisits(plan);
        assertThat(visits).extracting(visit -> visit.place().candidateId()).containsExactlyInAnyOrder(1L, 2L, 3L);
        for (PlannedVisit visit : visits) {
            assertThat(visit.visitId()).isNull(); // 새로 넣는 장소
            assertThat(visit.pinType()).isEqualTo(Visit.PinType.NONE);
            assertThat(visit.startTime()).matches("\\d{2}:\\d{2}");
            assertThat(visit.travelMinutes()).isEqualTo(ROUTE_MINUTES); // 숙소나 앞 장소에서 오는 실제 이동시간
            assertThat(visit.travelConfirmed()).isTrue();
        }
        assertThat(stayOf(visits, 1L)).isEqualTo(180);
        assertThat(stayOf(visits, 2L)).isEqualTo(90);
        assertThat(stayOf(visits, 3L)).isEqualTo(60);
        // 영업시간을 아직 읽지 않아 '영업시간 미확인'만 있다 -> 확인 필요
        assertThat(plan.status()).isEqualTo(AiPlanResponse.Status.NEEDS_CONFIRM);
        assertThat(plan.warnings()).extracting(AiPlanResponse.Warning::type)
                .containsOnly(AiPlanResponse.WarningType.OPENING_HOURS_UNKNOWN);
        assertThat(plan.unplacedPlaces()).isEmpty();
        assertThat(plan.requiredMissing()).isZero();
        assertThat(plan.travelMode()).isEqualTo(Trip.TravelMode.TRANSIT_WALK);
        assertThat(plan.travelTotal().recommendedOrderMinutes())
                .isLessThanOrEqualTo(plan.travelTotal().defaultOrderMinutes());
        assertThat(plan.baseline()).isEmpty();
    }

    @Test
    void 기존_방문은_체류시간을_유지하고_고정_방문은_날짜와_시간을_그대로_둔다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(2, 1, Category.FOOD, false),
                candidate(1, 0, Category.ATTRACTION, false)));
        VisitItem free = new VisitItem(501L, 1L, "10:00", 45, Visit.PinType.NONE, 3, null, null);
        VisitItem pinned = new VisitItem(502L, 2L, "14:00", 120, Visit.PinType.TIME, 1, null, null);
        given(scheduleService.readStored(TRIP_ID)).willReturn(timetable(List.of(free), List.of(pinned)));

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        PlannedVisit reused = visitOf(plan, 1L);
        assertThat(reused.visitId()).isEqualTo(501L);
        assertThat(reused.stayMinutes()).isEqualTo(45);
        assertThat(plan.days().get(1).visits()).extracting(PlannedVisit::visitId).contains(502L);
        PlannedVisit fixed = visitOf(plan, 2L);
        assertThat(fixed.visitId()).isEqualTo(502L);
        assertThat(fixed.startTime()).isEqualTo("14:00");
        assertThat(fixed.stayMinutes()).isEqualTo(120);
        assertThat(fixed.pinType()).isEqualTo(Visit.PinType.TIME);
        assertThat(allVisits(plan)).hasSize(2); // 고정된 후보를 다른 자리에 또 넣지 않는다
        // 생성 기준 상태 = 지금 일정의 방문 항목 ID·버전 (적용 때 비교)
        assertThat(plan.baseline()).containsExactly(new AiPlanResponse.BaseVisit(501L, 3),
                new AiPlanResponse.BaseVisit(502L, 1));
    }

    @Test
    void 같은_장소를_여러_번_넣은_방문은_하나만_쓰고_빠지는_수를_알려_준다() {
        // 후보 1: 고정 안 된 방문 2개 -> 앞의 501만 다시 씀 / 후보 2: 시간 고정 502 + 고정 안 된 504 -> 504는 빠짐
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.ATTRACTION, false),
                candidate(2, 1, Category.FOOD, false)));
        VisitItem first = new VisitItem(501L, 1L, "10:00", 45, Visit.PinType.NONE, 1, null, null);
        VisitItem again = new VisitItem(503L, 1L, "16:00", 45, Visit.PinType.NONE, 1, null, null);
        VisitItem pinned = new VisitItem(502L, 2L, "14:00", 60, Visit.PinType.TIME, 1, null, null);
        VisitItem besidePin = new VisitItem(504L, 2L, "18:00", 60, Visit.PinType.NONE, 1, null, null);
        given(scheduleService.readStored(TRIP_ID)).willReturn(timetable(List.of(first, again), List.of(pinned, besidePin)));

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        assertThat(allVisits(plan)).extracting(PlannedVisit::visitId).containsExactlyInAnyOrder(501L, 502L);
        assertThat(plan.repeatVisitsRemoved()).isEqualTo(2);
    }

    @Test
    void 위치를_모르는_필수_장소는_일정에_넣지_못한_장소이고_검토_필요() {
        CandidateResponse unknownPlace = new CandidateResponse(9L, Provider.KAKAO, "K9", "위치 모름", null,
                null, null, Category.ETC, true, MEMBER_ID, false);
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.CAFE, false), unknownPlace));

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(null));

        assertThat(plan.unplacedPlaces()).extracting(AiPlanResponse.Place::candidateId).containsExactly(9L);
        assertThat(plan.requiredMissing()).isEqualTo(1);
        assertThat(plan.warnings()).extracting(AiPlanResponse.Warning::type)
                .contains(AiPlanResponse.WarningType.REQUIRED_UNPLACED);
        assertThat(plan.status()).isEqualTo(AiPlanResponse.Status.NEEDS_REVIEW);
    }

    @Test
    void 이동시간을_확인하지_못한_구간이_있으면_검토_필요() {
        routeFails = true;
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.CAFE, false), candidate(2, 1, Category.CAFE, false)));

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, condition(lodging()));

        assertThat(plan.status()).isEqualTo(AiPlanResponse.Status.NEEDS_REVIEW);
        assertThat(plan.warnings()).extracting(AiPlanResponse.Warning::type)
                .contains(AiPlanResponse.WarningType.TRAVEL_UNCONFIRMED);
        assertThat(allVisits(plan)).extracting(PlannedVisit::travelConfirmed).contains(false);
    }

    @Test
    void 경로는_이번_추천에서_고른_이동수단과_도시_시간대로_조회한다() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, 0, Category.CAFE, false), candidate(2, 1, Category.CAFE, false)));
        AiConditionRequest byCar = new AiConditionRequest(Trip.TravelMode.CAR, Density.NORMAL, "09:00", "22:00",
                arrival(), "09:00", null, null, lodging());

        AiPlanResponse plan = service.recommend(TRIP_ID, MEMBER_ID, byCar);

        assertThat(plan.travelMode()).isEqualTo(Trip.TravelMode.CAR);
        verify(routeService, atLeastOnce()).lookupAndWait(eq(Trip.TravelMode.CAR), anyList(), any());
        verify(routeService, never()).lookupAndWait(eq(Trip.TravelMode.TRANSIT_WALK), anyList(), any());
    }

    // ===== 도우미 =====

    // 첫날 도착 장소·시각은 필수 (마지막 날 출발은 비워 둠)
    private static AiConditionRequest condition(PlaceInput lodging) {
        return new AiConditionRequest(Trip.TravelMode.TRANSIT_WALK, Density.NORMAL, "09:00", "22:00",
                arrival(), "09:00", null, null, lodging);
    }

    // 첫날 도착: 서울역
    private static PlaceInput arrival() {
        return new PlaceInput(Provider.KAKAO, "STATION", "서울역", null, new BigDecimal("37.5547"),
                new BigDecimal("126.9707"), Category.TRANSPORT);
    }

    // 서울시청 근처 숙소
    private static PlaceInput lodging() {
        return new PlaceInput(Provider.KAKAO, "HOTEL", "숙소", null, new BigDecimal("37.5660"),
                new BigDecimal("126.9780"), Category.LODGING);
    }

    // 서울 2일 여행 (기본 이동수단 대중교통+도보)
    private static TripDetailResponse trip() {
        CityResponse seoul = new CityResponse(1L, "서울", "Seoul", "KR", "Asia/Seoul", "UTC+9", City.MapProvider.KAKAO,
                new BigDecimal("37.5665"), new BigDecimal("126.9780"));
        return new TripDetailResponse(TRIP_ID, "서울 여행", seoul, DAY1, DAY2, 2, Trip.TravelMode.TRANSIT_WALK,
                TripMember.Role.OWNER, List.of(new TripDetailResponse.Day(1, DAY1), new TripDetailResponse.Day(2, DAY2)));
    }

    // 숙소에서 동쪽으로 약 1km씩 떨어진 카카오 장소
    private static CandidateResponse candidate(long id, int step, Category category, boolean required) {
        return new CandidateResponse(id, Provider.KAKAO, "K" + id, "장소" + id, "서울",
                new BigDecimal("37.5660"), new BigDecimal("126.9900").add(new BigDecimal("0.0110").multiply(BigDecimal.valueOf(step))),
                category, required, MEMBER_ID, false);
    }

    private static TimetableResponse timetable(List<VisitItem> day1, List<VisitItem> day2) {
        return new TimetableResponse(TRIP_ID, List.of(new TimetableResponse.Day(1, DAY1, day1),
                new TimetableResponse.Day(2, DAY2, day2)));
    }

    private static RouteSegmentResponse route(SegmentRequest segment, boolean fails) {
        return new RouteSegmentResponse(null, null, RouteSegment.Provider.KAKAO, segment.from().placeId(),
                segment.to().placeId(), RouteSegment.TravelMode.TRANSIT_WALK,
                fails ? Status.UNKNOWN : Status.CONFIRMED, fails ? null : ROUTE_MINUTES, fails ? null : 1_000L,
                List.of(), null, null, null, null, null, null, false);
    }

    private static List<PlannedVisit> allVisits(AiPlanResponse plan) {
        return plan.days().stream().flatMap(day -> day.visits().stream()).toList();
    }

    private static PlannedVisit visitOf(AiPlanResponse plan, long candidateId) {
        return allVisits(plan).stream().filter(visit -> visit.place().candidateId() == candidateId).findFirst()
                .orElseThrow();
    }

    private static int stayOf(List<PlannedVisit> visits, long candidateId) {
        return visits.stream().filter(visit -> visit.place().candidateId() == candidateId).findFirst().orElseThrow()
                .stayMinutes();
    }
}
