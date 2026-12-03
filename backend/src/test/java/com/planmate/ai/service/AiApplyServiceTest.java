package com.planmate.ai.service;

import com.planmate.ai.dto.AiApplyRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiPlanResponse.BaseVisit;
import com.planmate.ai.dto.AiPlanResponse.PlannedVisit;
import com.planmate.ai.dto.AiPlanResponse.Warning;
import com.planmate.ai.dto.AiPlanResponse.WarningType;
import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.participant.entity.TripMember;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.dto.ScheduleSaveRequest.Change;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.dto.TimetableResponse.VisitItem;
import com.planmate.schedule.entity.Visit.PinType;
import com.planmate.schedule.service.CandidateService;
import com.planmate.schedule.service.ScheduleSaveService;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** AIT-06-01 추천 적용: 다시 검사 -> 일정 변경 목록 -> B 일정 저장(SCH-06-01) 호출 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiApplyServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final String KEY = "apply-key-1";
    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 21);
    private static final LocalDate DAY2 = LocalDate.of(2026, 12, 22);

    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private DuplicateRequestChecker duplicateRequestChecker;
    @Mock
    private TripService tripService;
    @Mock
    private CandidateService candidateService;
    @Mock
    private ScheduleService scheduleService;
    @Mock
    private ScheduleSaveService scheduleSaveService;

    private AiApplyService service;
    private final TimetableResponse saved = new TimetableResponse(TRIP_ID, List.of());

    // 지금 일정: 1일차 501(c1, 10:00, 45분) · 503(c3, 15:00) / 2일차 504(c4, 날짜 고정 11:00) · 502(c2, 시간 고정 14:00)
    private final VisitItem v501 = visit(501, 1, "10:00", 45, PinType.NONE, 3);
    private final VisitItem v503 = visit(503, 3, "15:00", 60, PinType.NONE, 1);
    private final VisitItem v504 = visit(504, 4, "11:00", 60, PinType.DATE, 2);
    private final VisitItem v502 = visit(502, 2, "14:00", 120, PinType.TIME, 1);
    private final List<BaseVisit> baseline = List.of(new BaseVisit(501L, 3), new BaseVisit(503L, 1),
            new BaseVisit(504L, 2), new BaseVisit(502L, 1));

    @BeforeEach
    void setUp() {
        service = new AiApplyService(tripAccessChecker, duplicateRequestChecker, tripService, candidateService,
                scheduleService, scheduleSaveService);
        given(duplicateRequestChecker.findProcessed(any(), any())).willReturn(Optional.empty());
        given(tripService.getDetail(TRIP_ID, MEMBER_ID)).willReturn(trip(DAY1, DAY2));
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, false), candidate(2, false), candidate(3, false), candidate(4, false), candidate(5, false)));
        given(scheduleService.readStored(TRIP_ID)).willReturn(timetable(List.of(v501, v503), List.of(v504, v502)));
        given(scheduleSaveService.save(eq(TRIP_ID), eq(MEMBER_ID), any(ScheduleSaveRequest.class))).willReturn(saved);
    }

    // 추천안: 1일차 501을 09:15로, 새 장소 c5 추가 / 2일차 504는 같은 날 10:00으로, 502 그대로 / 503은 빠짐
    private AiPlanResponse plan(AiPlanResponse.Status status, List<Warning> warnings, List<BaseVisit> base) {
        return new AiPlanResponse(status, Trip.TravelMode.TRANSIT_WALK,
                List.of(new AiPlanResponse.Day(1, DAY1, List.of(
                                planned(501L, 1, "09:15", 45, PinType.NONE, true),
                                planned(null, 5, "11:00", 90, PinType.NONE, true)), null),
                        new AiPlanResponse.Day(2, DAY2, List.of(
                                planned(504L, 4, "10:00", 60, PinType.DATE, true),
                                planned(502L, 2, "14:00", 120, PinType.TIME, true)), null)),
                List.of(), warnings, 0, new AiPlanResponse.TravelTotal(60, 48, 48), base, 0);
    }

    private AiPlanResponse donePlan() {
        return plan(AiPlanResponse.Status.DONE, List.of(), baseline);
    }

    @Test
    void 추천안을_일정_변경_목록으로_바꿔_B_일정_저장을_한_번_부른다() {
        TimetableResponse result = service.apply(TRIP_ID, MEMBER_ID, new AiApplyRequest(KEY, false, donePlan()));

        assertThat(result).isSameAs(saved);
        ArgumentCaptor<ScheduleSaveRequest> captor = ArgumentCaptor.forClass(ScheduleSaveRequest.class);
        verify(scheduleSaveService).save(eq(TRIP_ID), eq(MEMBER_ID), captor.capture());
        assertThat(captor.getValue().requestKey()).isEqualTo(KEY);
        // 빠진 방문 삭제 -> 바뀐 방문 수정(날짜 고정은 같은 날 시간만) -> 새 장소 추가. 그대로인 시간 고정 502는 보내지 않음
        assertThat(captor.getValue().changes()).containsExactly(
                new Change(Change.Type.DELETE, 503L, null, null, null, null, null, null, null),
                new Change(Change.Type.UPDATE, 501L, null, 1, "09:15", 45, null, null, null),
                new Change(Change.Type.UPDATE, 504L, null, 2, "10:00", 60, null, null, null),
                new Change(Change.Type.ADD, null, 5L, 1, "11:00", 90, null, null, null));
    }

    @Test
    void 조회_참여자로_바뀌었으면_적용하지_않는다() {
        willThrow(new BusinessException(ErrorCode.AI_EDIT_PERMISSION_CHANGED))
                .given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID, ErrorCode.AI_EDIT_PERMISSION_CHANGED);

        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_EDIT_PERMISSION_CHANGED);
        verify(scheduleSaveService, never()).save(any(), any(), any());
    }

    @Test
    void 같은_요청_식별값을_이미_적용했으면_이미_적용한_추천() {
        given(duplicateRequestChecker.findProcessed(KEY, MEMBER_ID)).willReturn(Optional.of(mock(RequestLog.class)));

        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_ALREADY_APPLIED);
        verify(scheduleSaveService, never()).save(any(), any(), any());
    }

    @Test
    void 검토_필요_추천안은_사유별로_막는다() {
        AiPlanResponse missing = plan(AiPlanResponse.Status.NEEDS_REVIEW,
                List.of(new Warning(WarningType.REQUIRED_UNPLACED, null, 9L, null)), baseline);
        BusinessException required = exceptionOf(new AiApplyRequest(KEY, false, missing));
        assertThat(required.getErrorCode()).isEqualTo(ErrorCode.AI_REQUIRED_MISSING);
        assertThat(required.getFieldErrors()).containsExactly(
                new FieldErrorData("candidates[9]", AiApplyService.MSG_REQUIRED_ITEM));

        AiPlanResponse pinConflict = plan(AiPlanResponse.Status.NEEDS_REVIEW,
                List.of(new Warning(WarningType.PIN_CONFLICT, 2, null, 502L)), baseline);
        assertThat(codeOf(new AiApplyRequest(KEY, false, pinConflict))).isEqualTo(ErrorCode.AI_PIN_CONFLICT);

        AiPlanResponse travel = plan(AiPlanResponse.Status.NEEDS_REVIEW,
                List.of(new Warning(WarningType.TRAVEL_UNCONFIRMED, 1, 5L, null)), baseline);
        assertThat(codeOf(new AiApplyRequest(KEY, false, travel))).isEqualTo(ErrorCode.AI_TRAVEL_UNCONFIRMED);
        verify(scheduleSaveService, never()).save(any(), any(), any());
    }

    @Test
    void 확인_필요_추천안은_확인_체크가_있어야_적용한다() {
        AiPlanResponse confirm = plan(AiPlanResponse.Status.NEEDS_CONFIRM,
                List.of(new Warning(WarningType.OPENING_HOURS_UNKNOWN, 1, 5L, null)), baseline);

        assertThat(codeOf(new AiApplyRequest(KEY, false, confirm))).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThat(service.apply(TRIP_ID, MEMBER_ID, new AiApplyRequest(KEY, true, confirm))).isSameAs(saved);
    }

    @Test
    void 생성_뒤_방문_항목이_바뀌었으면_다시_추천받으라고_한다() {
        // 버전이 바뀜(다른 참여자가 수정·고정)
        List<BaseVisit> oldVersion = List.of(new BaseVisit(501L, 2), new BaseVisit(503L, 1),
                new BaseVisit(504L, 2), new BaseVisit(502L, 1));
        assertThat(codeOf(new AiApplyRequest(KEY, false, plan(AiPlanResponse.Status.DONE, List.of(), oldVersion))))
                .isEqualTo(ErrorCode.AI_PLAN_OUTDATED);
        // 새 방문이 생김
        given(scheduleService.readStored(TRIP_ID)).willReturn(
                timetable(List.of(v501, v503, visit(505, 5, "18:00", 60, PinType.NONE, 0)), List.of(v504, v502)));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_PLAN_OUTDATED);
        verify(scheduleSaveService, never()).save(any(), any(), any());
    }

    @Test
    void 메모만_바뀐_것은_막지_않는다() {
        VisitItem memoChanged = new VisitItem(501L, 1L, "10:00", 45, PinType.NONE, 3, null,
                new TimetableResponse.Memo("새 메모", MEMBER_ID, null, 5));
        given(scheduleService.readStored(TRIP_ID)).willReturn(timetable(List.of(memoChanged, v503), List.of(v504, v502)));

        assertThat(service.apply(TRIP_ID, MEMBER_ID, new AiApplyRequest(KEY, false, donePlan()))).isSameAs(saved);
    }

    @Test
    void 여행_기간이_바뀌었거나_추천안의_후보가_삭제됐으면_다시_추천받으라고_한다() {
        given(tripService.getDetail(TRIP_ID, MEMBER_ID)).willReturn(trip(DAY1, DAY2.plusDays(1)));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_PLAN_OUTDATED);

        given(tripService.getDetail(TRIP_ID, MEMBER_ID)).willReturn(trip(DAY1, DAY2));
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, false), candidate(2, false), candidate(3, false), candidate(4, false)));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_PLAN_OUTDATED);
    }

    @Test
    void 생성_뒤_필수로_바뀐_후보가_추천안에_없으면_필수_누락() {
        given(candidateService.getCandidates(TRIP_ID, MEMBER_ID)).willReturn(List.of(
                candidate(1, false), candidate(2, false), candidate(3, true), candidate(4, false), candidate(5, false)));

        BusinessException e = exceptionOf(new AiApplyRequest(KEY, false, donePlan()));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_REQUIRED_MISSING);
        assertThat(e.getFieldErrors()).containsExactly(new FieldErrorData("candidates[3]", AiApplyService.MSG_REQUIRED_ITEM));
    }

    @Test
    void 고정_방문을_옮기거나_뺀_추천안은_받지_않는다() {
        AiPlanResponse movedTimePin = new AiPlanResponse(AiPlanResponse.Status.DONE, Trip.TravelMode.TRANSIT_WALK,
                List.of(new AiPlanResponse.Day(1, DAY1, List.of(planned(501L, 1, "09:15", 45, PinType.NONE, true),
                                planned(503L, 3, "15:00", 60, PinType.NONE, true)), null),
                        new AiPlanResponse.Day(2, DAY2, List.of(planned(504L, 4, "11:00", 60, PinType.DATE, true),
                                planned(502L, 2, "15:00", 120, PinType.TIME, true)), null)),
                List.of(), List.of(), 0, new AiPlanResponse.TravelTotal(0, 0, 0), baseline, 0);
        assertThat(codeOf(new AiApplyRequest(KEY, false, movedTimePin))).isEqualTo(ErrorCode.INVALID_INPUT);

        AiPlanResponse droppedPin = new AiPlanResponse(AiPlanResponse.Status.DONE, Trip.TravelMode.TRANSIT_WALK,
                List.of(new AiPlanResponse.Day(1, DAY1, List.of(planned(501L, 1, "09:15", 45, PinType.NONE, true)), null),
                        new AiPlanResponse.Day(2, DAY2, List.of(planned(502L, 2, "14:00", 120, PinType.TIME, true)), null)),
                List.of(), List.of(), 0, new AiPlanResponse.TravelTotal(0, 0, 0), baseline, 0);
        assertThat(codeOf(new AiApplyRequest(KEY, false, droppedPin))).isEqualTo(ErrorCode.INVALID_INPUT);
        verify(scheduleSaveService, never()).save(any(), any(), any());
    }

    @Test
    void B_저장_실패를_적용_안내로_바꾼다() {
        failSaveWith(new BusinessException(ErrorCode.VISIT_PINNED, List.of(new FieldErrorData("changes[0]", "고정"))));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_PLAN_OUTDATED);

        failSaveWith(new BusinessException(ErrorCode.SCHEDULE_EDIT_PERMISSION_CHANGED));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_EDIT_PERMISSION_CHANGED);

        // 그사이 들어온 일정 때문에 형식 오류(하루 25개 초과 등) -> 추천 이후 일정이 바뀜
        failSaveWith(new BusinessException(ErrorCode.SCHEDULE_INVALID, List.of()));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_PLAN_OUTDATED);

        failSaveWith(new IllegalStateException("DB 오류"));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.AI_APPLY_FAILED);

        failSaveWith(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        assertThat(codeOf(new AiApplyRequest(KEY, false, donePlan()))).isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
    }

    // ===== 도우미 =====

    private ErrorCode codeOf(AiApplyRequest request) {
        return exceptionOf(request).getErrorCode();
    }

    private BusinessException exceptionOf(AiApplyRequest request) {
        try {
            service.apply(TRIP_ID, MEMBER_ID, request);
        } catch (BusinessException e) {
            return e;
        }
        throw new AssertionError("적용이 막히지 않았어요");
    }

    // 저장 호출을 다시 정할 때 이전 설정(예외)이 불리지 않도록 willThrow().given() 모양으로
    private void failSaveWith(RuntimeException error) {
        willThrow(error).given(scheduleSaveService).save(eq(TRIP_ID), eq(MEMBER_ID), any(ScheduleSaveRequest.class));
    }

    private static TripDetailResponse trip(LocalDate day1, LocalDate day2) {
        CityResponse seoul = new CityResponse(1L, "서울", "Seoul", "KR", "Asia/Seoul", "UTC+9", City.MapProvider.KAKAO,
                new BigDecimal("37.5665"), new BigDecimal("126.9780"));
        return new TripDetailResponse(TRIP_ID, "서울 여행", seoul, day1, day2, 2, Trip.TravelMode.TRANSIT_WALK,
                TripMember.Role.OWNER, List.of(new TripDetailResponse.Day(1, day1), new TripDetailResponse.Day(2, day2)));
    }

    private static CandidateResponse candidate(long id, boolean required) {
        return new CandidateResponse(id, Provider.KAKAO, "K" + id, "장소" + id, "서울", new BigDecimal("37.5660"),
                new BigDecimal("126.9900"), Category.CAFE, required, MEMBER_ID, false);
    }

    private static VisitItem visit(long visitId, long candidateId, String start, int stay, PinType pin, int version) {
        return new VisitItem(visitId, candidateId, start, stay, pin, version, null, null);
    }

    private static TimetableResponse timetable(List<VisitItem> day1, List<VisitItem> day2) {
        return new TimetableResponse(TRIP_ID, List.of(new TimetableResponse.Day(1, DAY1, day1),
                new TimetableResponse.Day(2, DAY2, day2)));
    }

    private static PlannedVisit planned(Long visitId, long candidateId, String start, int stay, PinType pin,
                                        boolean confirmed) {
        return new PlannedVisit(visitId, start, stay, pin, 12, confirmed,
                new AiPlanResponse.Place(candidateId, Provider.KAKAO, "K" + candidateId, "장소" + candidateId, "서울",
                        new BigDecimal("37.5660"), new BigDecimal("126.9900"), Category.CAFE, false));
    }
}
