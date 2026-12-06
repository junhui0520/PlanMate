package com.planmate.route.service;

import com.planmate.budget.dto.RouteFareItemRequest;
import com.planmate.budget.entity.BudgetItem.CalcType;
import com.planmate.budget.service.BudgetService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.route.dto.FarePreviewResponse;
import com.planmate.route.dto.FarePreviewResponse.FareKind;
import com.planmate.route.dto.FareReflectRequest;
import com.planmate.route.dto.FareReflectRequest.SegmentKey;
import com.planmate.route.dto.FareReflectResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.entity.FareExpenseLink;
import com.planmate.route.entity.FareExpenseLink.Unit;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import com.planmate.route.repository.FareExpenseLinkRepository;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.service.ScheduleService;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/** RTE-03-02 교통비 경비 반영: 미리보기·일차별·구간별·이미 반영·두 방식 금지·연결 구간 바뀜 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FareServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final LocalDateTime FETCHED = LocalDateTime.of(2026, 12, 7, 10, 0);

    @Mock
    private ScheduleService scheduleService;
    @Mock
    private BudgetService budgetService;
    @Mock
    private FareExpenseLinkRepository fareExpenseLinkRepository;
    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private PlatformTransactionManager transactionManager;

    private FareService service;
    private final List<FareExpenseLink> links = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new FareService(scheduleService, budgetService, fareExpenseLinkRepository, tripRepository,
                tripAccessChecker, transactionManager);
        given(fareExpenseLinkRepository.findByTripIdOrderByLinkIdAsc(TRIP_ID)).willReturn(links);
        given(tripRepository.findByIdForUpdate(TRIP_ID)).willReturn(Optional.of(mock(Trip.class)));
        given(budgetService.createRouteFareItem(any())).willReturn(77L, 78L, 79L);
    }

    // 1일차: 방문 10 -> 11 -> 12 -> 13. 구간 10->11 1,500원 / 11->12 도보 / 12->13 요금 미확인
    private void givenDay(RouteSegmentResponse... segments) {
        List<TimetableResponse.VisitItem> visits = List.of(visit(10L), visit(11L), visit(12L), visit(13L));
        TimetableResponse.Day day = new TimetableResponse.Day(1, LocalDate.of(2026, 12, 25), visits, List.of(segments));
        given(scheduleService.read(TRIP_ID, 1)).willReturn(new TimetableResponse(TRIP_ID, List.of(day)));
    }

    private static TimetableResponse.VisitItem visit(Long visitId) {
        return new TimetableResponse.VisitItem(visitId, visitId + 100, "10:00", 60, Visit.PinType.NONE, 1, null, null);
    }

    private static RouteSegmentResponse transit(Long from, Long to, String fare) {
        return segment(from, to, TravelMode.TRANSIT_WALK, RouteSegmentResponse.Status.CONFIRMED,
                fare == null ? null : new BigDecimal(fare), fare == null ? null : "KRW",
                fare == null ? null : FareBasis.PER_PERSON);
    }

    private static RouteSegmentResponse walk(Long from, Long to) {
        return segment(from, to, TravelMode.WALK, RouteSegmentResponse.Status.CONFIRMED, null, null, null);
    }

    private static RouteSegmentResponse segment(Long from, Long to, TravelMode mode, RouteSegmentResponse.Status status,
                                                BigDecimal fare, String currency, FareBasis basis) {
        return new RouteSegmentResponse(from, to, Provider.KAKAO, "p" + from, "p" + to, mode, status,
                status == RouteSegmentResponse.Status.CONFIRMED ? 20 : null, 3200L, List.of(), null, fare, currency,
                basis, Source.KAKAO, FETCHED, false);
    }

    private static FareReflectRequest segmentRequest(boolean update, SegmentKey... keys) {
        return new FareReflectRequest(1, Unit.SEGMENT, List.of(keys), update);
    }

    // ===== 미리보기 =====

    @Test
    void 미리보기는_일차_합계와_구간별_요금과_미확인_건수를_준다() {
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, null));

        FarePreviewResponse preview = service.preview(TRIP_ID, MEMBER_ID, 1);

        then(tripAccessChecker).should().requireParticipant(TRIP_ID, MEMBER_ID);
        assertThat(preview.dayTotals()).hasSize(1);
        assertThat(preview.dayTotals().get(0).amount()).isEqualByComparingTo("1500");
        assertThat(preview.dayTotals().get(0).fareBasis()).isEqualTo(FareBasis.PER_PERSON);
        assertThat(preview.segments()).extracting(FarePreviewResponse.SegmentFare::kind)
                .containsExactly(FareKind.FARE, FareKind.FREE, FareKind.UNKNOWN);
        assertThat(preview.unknownCount()).isEqualTo(1);
        assertThat(preview.dayUnitAvailable()).isTrue();
        assertThat(preview.segmentUnitAvailable()).isTrue();
        assertThat(preview.changedLinks()).isEmpty();
        then(budgetService).shouldHaveNoInteractions(); // 미리보기는 경비를 바꾸지 않는다
    }

    // ===== 일차별 합계 =====

    @Test
    void 일차별_합계는_통화마다_경비_하나를_1인당으로_만들고_연결을_남긴다() {
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, "1200"));

        FareReflectResponse result = service.reflect(TRIP_ID, MEMBER_ID,
                new FareReflectRequest(1, Unit.DAY, null, false));

        ArgumentCaptor<RouteFareItemRequest> item = ArgumentCaptor.forClass(RouteFareItemRequest.class);
        then(budgetService).should().createRouteFareItem(item.capture());
        assertThat(item.getValue().name()).isEqualTo("1일차 교통비");
        assertThat(item.getValue().amount()).isEqualByComparingTo("2700");
        assertThat(item.getValue().currency()).isEqualTo("KRW");
        assertThat(item.getValue().calcType()).isEqualTo(CalcType.PER_PERSON); // 인원 곱하기는 D
        assertThat(item.getValue().fareBasis()).isEqualTo(FareBasis.PER_PERSON);
        ArgumentCaptor<FareExpenseLink> link = ArgumentCaptor.forClass(FareExpenseLink.class);
        then(fareExpenseLinkRepository).should().save(link.capture());
        assertThat(link.getValue().getLinkUnit()).isEqualTo(Unit.DAY);
        assertThat(link.getValue().getItemId()).isEqualTo(77L);
        assertThat(link.getValue().getFromVisitId()).isNull();
        assertThat(result.created()).isEqualTo(1);
    }

    @Test
    void 통행료는_전체_금액으로_넘긴다() {
        assertThat(FareService.calcTypeOf(FareBasis.PER_VEHICLE)).isEqualTo(CalcType.TOTAL);
        assertThat(FareService.calcTypeOf(FareBasis.PER_PERSON)).isEqualTo(CalcType.PER_PERSON);
    }

    @Test
    void 미확인뿐이면_반영할_교통비가_없다() {
        givenDay(transit(10L, 11L, null), walk(11L, 12L));

        assertThatThrownBy(() -> service.reflect(TRIP_ID, MEMBER_ID, new FareReflectRequest(1, Unit.DAY, null, false)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FARE_NOTHING_TO_REFLECT));
        then(budgetService).shouldHaveNoInteractions();
    }

    // ===== 구간별 =====

    @Test
    void 구간별은_고른_구간_중_요금이_확인된_구간만_반영한다() {
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, "1200"));

        FareReflectResponse result = service.reflect(TRIP_ID, MEMBER_ID, segmentRequest(false,
                new SegmentKey(10L, 11L), new SegmentKey(11L, 12L), new SegmentKey(12L, 13L), new SegmentKey(12L, 13L)));

        ArgumentCaptor<RouteFareItemRequest> items = ArgumentCaptor.forClass(RouteFareItemRequest.class);
        then(budgetService).should(org.mockito.Mockito.times(2)).createRouteFareItem(items.capture());
        assertThat(items.getAllValues()).extracting(RouteFareItemRequest::name)
                .containsExactly("1일차 교통비 1→2", "1일차 교통비 3→4"); // 도보·중복은 빠짐
        assertThat(result.created()).isEqualTo(2);
    }

    @Test
    void 구간별_경비_이름은_장소_이름으로_하고_50자를_넘으면_줄인다() {
        // 화면이 보낸 이름(구글 장소)으로 이름을 만든다. 같은 구간이 이름만 다르게 두 번 와도 한 번만
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, "1200"));

        service.reflect(TRIP_ID, MEMBER_ID, segmentRequest(false,
                new SegmentKey(10L, 11L, "하카타역", "텐진역"), new SegmentKey(10L, 11L, "다른 이름", "다른 이름")));

        ArgumentCaptor<RouteFareItemRequest> item = ArgumentCaptor.forClass(RouteFareItemRequest.class);
        then(budgetService).should().createRouteFareItem(item.capture());
        assertThat(item.getValue().name()).isEqualTo("1일차 교통비 하카타역→텐진역");

        String longName = "가나다라마바사아자차카타파하".repeat(3);
        String shortened = FareService.segmentItemName(1, 0, longName, longName);
        assertThat(shortened.codePointCount(0, shortened.length())).isEqualTo(50);
        assertThat(shortened).startsWith("1일차 교통비 가나다").contains("…→");
        assertThat(FareService.segmentItemName(2, 0, null, "텐진역")).isEqualTo("2일차 교통비 1→2"); // 이름을 모름
        assertThat(FareService.cleanName("  하카타\u0007역 ")).isEqualTo("하카타역");
    }

    @Test
    void 이미_반영된_구간은_바꾸기를_고르면_금액만_바꾸고_아니면_건너뛴다() {
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, "1200"));
        FareExpenseLink reflected = FareExpenseLink.forSegment(TRIP_ID, 1, 10L, 11L, 5L, new BigDecimal("1400"), "KRW",
                FETCHED);
        links.add(reflected);

        FareReflectResponse skipped = service.reflect(TRIP_ID, MEMBER_ID, segmentRequest(false, new SegmentKey(10L, 11L)));
        assertThat(skipped.skipped()).isEqualTo(1);
        then(budgetService).should(never()).changeRouteFareAmount(anyLong(), anyLong(), anyLong(), any(), any(), any(), any());

        FareReflectResponse updated = service.reflect(TRIP_ID, MEMBER_ID, segmentRequest(true, new SegmentKey(10L, 11L)));
        assertThat(updated.updated()).isEqualTo(1);
        then(budgetService).should().changeRouteFareAmount(eq(TRIP_ID), eq(5L), eq(MEMBER_ID),
                eq(new BigDecimal("1500")), eq(Source.KAKAO), eq(FETCHED), eq(FareBasis.PER_PERSON));
        assertThat(reflected.getAmount()).isEqualByComparingTo("1500");
        then(budgetService).should(never()).createRouteFareItem(any()); // 새 경비를 만들지 않음
    }

    // ===== 두 방식 금지·연결 구간 바뀜 =====

    @Test
    void 같은_일차를_일차별과_구간별로_함께_반영하지_않는다() {
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, "1200"));
        links.add(FareExpenseLink.forDay(TRIP_ID, 1, 6L, new BigDecimal("2700"), "KRW", FETCHED));

        FarePreviewResponse preview = service.preview(TRIP_ID, MEMBER_ID, 1);
        assertThat(preview.segmentUnitAvailable()).isFalse();
        assertThat(preview.dayTotals().get(0).reflected().itemId()).isEqualTo(6L);

        assertThatThrownBy(() -> service.reflect(TRIP_ID, MEMBER_ID, segmentRequest(false, new SegmentKey(10L, 11L))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        then(budgetService).shouldHaveNoInteractions();
    }

    @Test
    void 방문이_지워진_연결은_같은_구간_검사에서_빠지고_연결_구간이_바뀌었어요로_보인다() {
        givenDay(transit(10L, 11L, "1500"), walk(11L, 12L), transit(12L, 13L, "1200"));
        links.add(FareExpenseLink.forSegment(TRIP_ID, 1, null, null, 9L, new BigDecimal("1300"), "KRW", FETCHED));

        FarePreviewResponse preview = service.preview(TRIP_ID, MEMBER_ID, 1);
        assertThat(preview.changedLinks()).extracting(FarePreviewResponse.ChangedLink::itemId).containsExactly(9L);
        assertThat(preview.segments().get(0).reflected()).isNull();
        assertThat(preview.dayUnitAvailable()).isFalse(); // 이 일차는 구간별로 반영된 경비가 남아 있음

        FareReflectResponse result = service.reflect(TRIP_ID, MEMBER_ID, segmentRequest(false, new SegmentKey(10L, 11L)));
        assertThat(result.created()).isEqualTo(1); // 빈 연결과 같은 구간으로 보지 않고 새로 만듦
    }

    @Test
    void 조회_참여자는_반영할_수_없다() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED))
                .given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID);

        assertThatThrownBy(() -> service.reflect(TRIP_ID, MEMBER_ID, new FareReflectRequest(1, Unit.DAY, null, false)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EDIT_PERMISSION_DENIED));
        then(scheduleService).shouldHaveNoInteractions();
        then(budgetService).shouldHaveNoInteractions();
    }
}
