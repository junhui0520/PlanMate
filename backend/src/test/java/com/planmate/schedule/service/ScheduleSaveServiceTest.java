package com.planmate.schedule.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.dto.SyncMessage.ChangedTarget;
import com.planmate.collab.service.SyncService;
import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.service.NotificationService;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.schedule.dto.ScheduleSaveRequest.Change.Type;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.entity.Visit.PinType;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.entity.VisitMemo;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitMemoRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * SCH-06-01 일정 저장 확인: SCH-02-01 추가·삭제, SCH-03-01 순서 변경, SCH-04-01 수정, SCH-04-02 고정, SCH-05-01 메모.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT) // 오류로 멈추는 경우엔 일부 준비값을 쓰지 않음
class ScheduleSaveServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final String KEY = "req-1";

    @Mock
    private VisitRepository visitRepository;
    @Mock
    private VisitMemoRepository visitMemoRepository;
    @Mock
    private TripCandidateRepository tripCandidateRepository;
    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripDayRepository tripDayRepository;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private DuplicateRequestChecker duplicateRequestChecker;
    @Mock
    private PlaceDetailService placeDetailService;
    @Mock
    private SyncService syncService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private ScheduleService scheduleService;
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private ScheduleSaveService scheduleSaveService;

    private final TimetableResponse latest = new TimetableResponse(TRIP_ID, List.of());
    private final TripCandidate tower = kakao(301L, "ATTRACTION");   // 관광명소 180분
    private final TripCandidate cafe = kakao(302L, "CAFE");          // 카페 60분
    private final TripCandidate airport = kakao(303L, "TRANSPORT");  // 권장값 없음 -> 30분
    private final TripCandidate sushi = google(304L, "ChIJsushi");   // 구글: 카테고리 저장 안 함

    @BeforeEach
    void setUp() {
        given(tripRepository.findByIdForUpdate(TRIP_ID)).willReturn(Optional.of(mock(Trip.class)));
        given(tripDayRepository.findByTripIdOrderByDayNoAsc(TRIP_ID)).willReturn(List.of(
                TripDay.of(TRIP_ID, 1, LocalDate.of(2026, 12, 20)),
                TripDay.of(TRIP_ID, 2, LocalDate.of(2026, 12, 21)),
                TripDay.of(TRIP_ID, 3, LocalDate.of(2026, 12, 22))));
        given(tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(TRIP_ID))
                .willReturn(List.of(sushi, airport, cafe, tower));
        given(duplicateRequestChecker.findProcessed(KEY, MEMBER_ID)).willReturn(Optional.empty());
        given(scheduleService.read(TRIP_ID)).willReturn(latest);
        givenVisits();
        // C 권장 체류시간 (공용 DB 기준 데이터와 같은 값, 카테고리를 모르면 기타 60분)
        Map<Category, Integer> stays = Map.of(Category.ATTRACTION, 180, Category.FOOD, 90, Category.CAFE, 60,
                Category.SHOPPING, 90, Category.ETC, 60);
        given(placeDetailService.getDefaultStayMinutes(nullable(Category.class))).willAnswer(invocation -> {
            Category category = invocation.getArgument(0);
            return category == null ? 60 : stays.getOrDefault(category, 30);
        });
        // 새 방문 항목 저장 시 ID를 붙여 준다 (DB 시퀀스 대신)
        AtomicLong ids = new AtomicLong(900);
        given(visitRepository.saveAll(anyList())).willAnswer(invocation -> {
            List<Visit> saved = invocation.getArgument(0);
            saved.forEach(visit -> ReflectionTestUtils.setField(visit, "visitId", ids.incrementAndGet()));
            return saved;
        });
    }

    // ===== SCH-02-01 추가 =====

    @Test
    void 일정이_없는_날에_추가하면_09시_권장_체류시간으로_저장하고_최신_시간표를_돌려준다() {
        TimetableResponse res = save(add(301L, 1));

        Visit visit = savedVisits().getFirst();
        assertThat(visit.getDayNo()).isEqualTo(1);
        assertThat(visit.getStartTime()).isEqualTo("09:00");
        assertThat(visit.getStayMinutes()).isEqualTo(180);
        assertThat(visit.getPinType()).isEqualTo(PinType.NONE);
        assertThat(visit.getVersion()).isEqualTo(1);
        assertThat(res).isSameAs(latest);
        then(duplicateRequestChecker).should().record(KEY, MEMBER_ID, TRIP_ID);
        then(syncService).should().publishVersionedChange(TRIP_ID, ChangeType.VISIT,
                List.of(new ChangedTarget(901L, 1)), MEMBER_ID);
    }

    @Test
    void 그날_마지막_일정의_종료시각을_5분_단위로_올려_뒤에_넣는다() {
        givenVisits(visit(11L, 302L, 1, "10:00", 92), visit(12L, 302L, 1, "08:00", 30)); // 마지막 = 10:00 시작, 11:32 종료

        save(add(303L, 1));

        Visit visit = savedVisits().getFirst();
        assertThat(visit.getStartTime()).isEqualTo("11:35");
        assertThat(visit.getStayMinutes()).isEqualTo(30); // 교통: 권장값 없음
    }

    @Test
    void 계산한_방문시간이_23시55분을_넘으면_23시55분() {
        givenVisits(visit(11L, 302L, 1, "23:00", 120)); // 다음날 01:00 종료

        save(add(302L, 1));

        assertThat(savedVisits().getFirst().getStartTime()).isEqualTo("23:55");
    }

    @Test
    void 같은_요청에서_연달아_추가하면_앞에서_추가한_일정_뒤에_넣는다() {
        save(add(301L, 2), add(302L, 2));

        List<Visit> saved = savedVisits();
        assertThat(saved).extracting(Visit::getStartTime).containsExactly("09:00", "12:00");
    }

    @Test
    void 같은_장소를_두_번_방문하도록_추가할_수_있다() {
        givenVisits(visit(11L, 301L, 1, "09:00", 60));

        save(add(301L, 1));

        assertThat(savedVisits().getFirst().getCandidateId()).isEqualTo(301L);
    }

    @Test
    void 구글_장소는_C의_장소_정보로_카테고리를_받아_권장_체류시간을_정한다() {
        given(tripCandidateRepository.findByTripIdAndCandidateIdIn(eq(TRIP_ID), any())).willReturn(List.of(sushi));
        given(placeDetailService.getGooglePlaces(List.of("ChIJsushi"))).willReturn(List.of(googlePlace(Category.FOOD)));

        save(add(304L, 1));

        assertThat(savedVisits().getFirst().getStayMinutes()).isEqualTo(90); // 식당
    }

    @Test
    void 구글_장소_정보를_받지_못하면_기타_60분() {
        given(tripCandidateRepository.findByTripIdAndCandidateIdIn(eq(TRIP_ID), any())).willReturn(List.of(sushi));
        given(placeDetailService.getGooglePlaces(List.of("ChIJsushi"))).willReturn(List.of(googlePlace(null)));

        save(add(304L, 1));

        assertThat(savedVisits().getFirst().getStayMinutes()).isEqualTo(60);
    }

    @Test
    void 시간을_보내면_그_값으로_추가하고_구글을_부르지_않는다() {
        save(new ScheduleSaveRequest.Change(Type.ADD, null, 304L, 3, "14:05", 45, null, null, null));

        Visit visit = savedVisits().getFirst();
        assertThat(visit.getStartTime()).isEqualTo("14:05");
        assertThat(visit.getStayMinutes()).isEqualTo(45);
        then(placeDetailService).should(never()).getGooglePlaces(anyList());
    }

    @Test
    void 그날_25개면_추가하지_못한다() {
        List<Visit> full = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            full.add(visit(100L + i, 302L, 1, "09:00", 10));
        }
        givenVisits(full.toArray(Visit[]::new));

        assertInvalid(List.of(add(301L, 1)), List.of(new FieldErrorData("changes[0]", "그날은 이미 25개의 일정이 있어요.")));
    }

    @Test
    void 방문시간이_5분_단위가_아니거나_체류시간이_범위_밖이면_항목별_문구() {
        assertInvalid(List.of(
                        new ScheduleSaveRequest.Change(Type.ADD, null, 301L, 1, "10:03", 60, null, null, null),
                        new ScheduleSaveRequest.Change(Type.ADD, null, 301L, 1, "25:00", 60, null, null, null),
                        new ScheduleSaveRequest.Change(Type.ADD, null, 301L, 1, "10:00", 800, null, null, null),
                        new ScheduleSaveRequest.Change(Type.ADD, null, 301L, 1, "10:00", 7, null, null, null)),
                List.of(new FieldErrorData("changes[0]", "방문시간은 5분 단위로 입력해 주세요."),
                        new FieldErrorData("changes[1]", "방문시간은 5분 단위로 입력해 주세요."),
                        new FieldErrorData("changes[2]", "체류시간은 10분~720분 사이로 입력해 주세요."),
                        new FieldErrorData("changes[3]", "체류시간은 10분~720분 사이로 입력해 주세요.")));
    }

    @Test
    void 여행_기간_밖_일차나_이_여행_후보가_아니면_형식_오류() {
        assertInvalid(List.of(add(301L, 4), add(999L, 1)),
                List.of(new FieldErrorData("changes[0]", "입력값을 확인해 주세요."),
                        new FieldErrorData("changes[1]", "입력값을 확인해 주세요.")));
    }

    // ===== SCH-03-01 순서 변경 · SCH-04-01 수정 =====

    @Test
    void 수정하면_보낸_칸만_바꾸고_버전을_올려_전파한다() {
        Visit target = visit(11L, 301L, 1, "10:00", 60);
        givenVisits(target, visit(12L, 302L, 1, "11:00", 60));

        save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, null, "11:30", null, null, null, null)); // 드래그: 방문시간만

        assertThat(target.getStartTime()).isEqualTo("11:30");
        assertThat(target.getStayMinutes()).isEqualTo(60);
        assertThat(target.getDayNo()).isEqualTo(1);
        assertThat(target.getVersion()).isEqualTo(2);
        then(syncService).should().publishVersionedChange(TRIP_ID, ChangeType.VISIT,
                List.of(new ChangedTarget(11L, 2)), MEMBER_ID);
    }

    @Test
    void 날짜를_바꾸면_그날에_넣는다_다른_항목_시간은_그대로() {
        Visit target = visit(11L, 301L, 1, "10:00", 60);
        Visit other = visit(12L, 302L, 2, "10:30", 60);
        givenVisits(target, other);

        save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, 2, "10:00", 120, null, null, null)); // 겹쳐도 저장(경고만)

        assertThat(target.getDayNo()).isEqualTo(2);
        assertThat(target.getStayMinutes()).isEqualTo(120);
        assertThat(other.getStartTime()).isEqualTo("10:30");
        assertThat(other.getVersion()).isEqualTo(1);
    }

    @Test
    void 이미_삭제된_일정을_저장하면_오류() {
        assertThatThrownBy(() -> save(new ScheduleSaveRequest.Change(Type.UPDATE, 77L, null, null, "10:00", null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.VISIT_ALREADY_DELETED);
    }

    // ===== SCH-04-02 고정 =====

    @Test
    void 시간_고정_항목의_시간을_풀지_않고_바꾸면_고정_오류() {
        Visit pinned = visit(11L, 301L, 1, "10:00", 60);
        pinned.change(1, "10:00", 60, PinType.TIME);
        givenVisits(pinned);

        assertThatThrownBy(() -> save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, null, "11:00", null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    BusinessException be = (BusinessException) e;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.VISIT_PINNED);
                    assertThat(be.getFieldErrors()).containsExactly(new FieldErrorData("changes[0]", "고정을 풀어야 바꿀 수 있어요."));
                });
        assertThat(pinned.getStartTime()).isEqualTo("10:00");
        then(duplicateRequestChecker).should(never()).record(anyString(), anyLong(), anyLong());
    }

    @Test
    void 풀고_저장하면_고정_해제와_변경을_한_번에_저장한다() {
        Visit pinned = visit(11L, 301L, 1, "10:00", 60);
        pinned.change(1, "10:00", 60, PinType.TIME);
        givenVisits(pinned);

        save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, 2, "11:00", null, null, true, null));

        assertThat(pinned.getPinType()).isEqualTo(PinType.NONE);
        assertThat(pinned.getDayNo()).isEqualTo(2);
        assertThat(pinned.getStartTime()).isEqualTo("11:00");
    }

    @Test
    void 날짜_고정은_같은_날_안에서_시간을_바꿀_수_있지만_날짜는_못_바꾼다() {
        Visit pinned = visit(11L, 301L, 1, "10:00", 60);
        pinned.change(1, "10:00", 60, PinType.DATE);
        givenVisits(pinned);

        save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, null, "13:00", null, null, null, null));
        assertThat(pinned.getStartTime()).isEqualTo("13:00");
        assertThat(pinned.getPinType()).isEqualTo(PinType.DATE);

        assertThatThrownBy(() -> save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, 2, null, null, null, null, null)))
                .extracting("errorCode").isEqualTo(ErrorCode.VISIT_PINNED);
    }

    @Test
    void 수정_창에서_고정을_설정한다() {
        Visit target = visit(11L, 301L, 1, "10:00", 60);
        givenVisits(target);

        save(new ScheduleSaveRequest.Change(Type.UPDATE, 11L, null, null, null, null, PinType.TIME, null, null));

        assertThat(target.getPinType()).isEqualTo(PinType.TIME);
        assertThat(target.getVersion()).isEqualTo(2);
    }

    // ===== SCH-02-01 삭제 =====

    @Test
    void 삭제하면_그_방문만_지우고_버전_없이_전파한다() {
        givenVisits(visit(11L, 301L, 1, "10:00", 60), visit(12L, 301L, 2, "10:00", 60)); // 같은 장소 다른 방문

        save(new ScheduleSaveRequest.Change(Type.DELETE, 11L, null, null, null, null, null, null, null));

        then(visitRepository).should().deleteAllById(java.util.Set.of(11L));
        then(syncService).should().publishVersionedChange(TRIP_ID, ChangeType.VISIT,
                java.util.Collections.singletonList(new ChangedTarget(11L, null)), MEMBER_ID);
    }

    @Test
    void 고정_항목은_삭제하지_못한다() {
        Visit pinned = visit(11L, 301L, 1, "10:00", 60);
        pinned.change(1, "10:00", 60, PinType.DATE);
        givenVisits(pinned);

        assertThatThrownBy(() -> save(new ScheduleSaveRequest.Change(Type.DELETE, 11L, null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getFieldErrors())
                        .containsExactly(new FieldErrorData("changes[0]", "고정을 해제한 뒤 삭제할 수 있어요.")));
        then(visitRepository).should(never()).deleteAllById(any());
    }

    // ===== 전체 저장 / 일부만 저장 금지 =====

    @Test
    void 하나라도_오류면_아무것도_저장하지_않는다() {
        givenVisits(visit(11L, 301L, 1, "10:00", 60));

        assertThatThrownBy(() -> save(
                add(302L, 1),
                new ScheduleSaveRequest.Change(Type.DELETE, 11L, null, null, null, null, null, null, null),
                new ScheduleSaveRequest.Change(Type.ADD, null, 301L, 1, "10:01", 60, null, null, null)))
                .extracting("errorCode").isEqualTo(ErrorCode.SCHEDULE_INVALID);

        then(visitRepository).should(never()).saveAll(anyList());
        then(visitRepository).should(never()).deleteAllById(any());
        then(syncService).should(never()).publishVersionedChange(any(), any(), anyList(), any());
    }

    @Test
    void 같은_요청_식별값이면_다시_저장하지_않고_지금_시간표를_돌려준다() {
        given(duplicateRequestChecker.findProcessed(KEY, MEMBER_ID)).willReturn(Optional.of(mock(RequestLog.class)));

        TimetableResponse res = save(add(301L, 1));

        assertThat(res).isSameAs(latest);
        then(visitRepository).should(never()).saveAll(anyList());
        then(duplicateRequestChecker).should(never()).record(anyString(), anyLong(), anyLong());
    }

    @Test
    void 편집_권한이_바뀌면_저장하지_않고_구글도_부르지_않는다() {
        willThrow(new BusinessException(ErrorCode.SCHEDULE_EDIT_PERMISSION_CHANGED))
                .given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID, ErrorCode.SCHEDULE_EDIT_PERMISSION_CHANGED);

        assertThatThrownBy(() -> save(add(304L, 1)))
                .extracting("errorCode").isEqualTo(ErrorCode.SCHEDULE_EDIT_PERMISSION_CHANGED);
        then(placeDetailService).should(never()).getGooglePlaces(anyList());
        then(tripRepository).should(never()).findByIdForUpdate(any());
    }

    // ===== SCH-05-01 메모 =====

    @Test
    void 메모를_처음_쓰면_새로_저장하고_방문_ID로_전파한다() {
        givenVisits(visit(11L, 301L, 1, "10:00", 60));
        given(visitMemoRepository.findByVisitId(11L)).willReturn(Optional.empty());

        save(memo(11L, "입장권 미리 사기\n<b>현금</b>"));

        ArgumentCaptor<VisitMemo> captor = ArgumentCaptor.forClass(VisitMemo.class);
        then(visitMemoRepository).should().save(captor.capture());
        assertThat(captor.getValue().getContent()).isEqualTo("입장권 미리 사기\n<b>현금</b>"); // 글자 그대로
        assertThat(captor.getValue().getUpdatedBy()).isEqualTo(MEMBER_ID);
        assertThat(captor.getValue().getVersion()).isEqualTo(1);
    }

    @Test
    void 있는_메모를_고치면_버전을_올린다() {
        givenVisits(visit(11L, 301L, 1, "10:00", 60));
        VisitMemo memo = VisitMemo.create(11L, "처음", 2L);
        given(visitMemoRepository.findByVisitId(11L)).willReturn(Optional.of(memo));

        save(memo(11L, "고침"));

        assertThat(memo.getContent()).isEqualTo("고침");
        assertThat(memo.getUpdatedBy()).isEqualTo(MEMBER_ID);
        assertThat(memo.getVersion()).isEqualTo(2);
        then(syncService).should().publishVersionedChange(TRIP_ID, ChangeType.MEMO,
                List.of(new ChangedTarget(11L, 2)), MEMBER_ID);
    }

    @Test
    void 내용을_다_지우고_완료하면_메모를_삭제한다() {
        givenVisits(visit(11L, 301L, 1, "10:00", 60));
        VisitMemo memo = VisitMemo.create(11L, "처음", 2L);
        given(visitMemoRepository.findByVisitId(11L)).willReturn(Optional.of(memo));

        save(memo(11L, "  \n "));

        then(visitMemoRepository).should().delete(memo);
    }

    @Test
    void 메모가_1000자를_넘으면_형식_오류() {
        givenVisits(visit(11L, 301L, 1, "10:00", 60));

        assertThatThrownBy(() -> save(memo(11L, "가".repeat(1001))))
                .extracting("errorCode").isEqualTo(ErrorCode.SCHEDULE_INVALID);
        then(visitMemoRepository).should(never()).save(any());
    }

    // ===== 도우미 =====

    private TimetableResponse save(ScheduleSaveRequest.Change... changes) {
        return scheduleSaveService.save(TRIP_ID, MEMBER_ID, new ScheduleSaveRequest(KEY, List.of(changes)));
    }

    private void assertInvalid(List<ScheduleSaveRequest.Change> changes, List<FieldErrorData> expected) {
        assertThatThrownBy(() -> scheduleSaveService.save(TRIP_ID, MEMBER_ID, new ScheduleSaveRequest(KEY, changes)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    BusinessException be = (BusinessException) e;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.SCHEDULE_INVALID);
                    assertThat(be.getFieldErrors()).containsExactlyElementsOf(expected);
                });
        then(visitRepository).should(never()).saveAll(anyList());
    }

    // ===== COL-06-01 바뀐 항목 점 =====

    @Test
    void 추가_메모_삭제한_방문을_모두_일정_변경_알림으로_남긴다() {
        givenVisits(visit(11L, 302L, 1, "10:00", 60), visit(12L, 302L, 1, "12:00", 60));

        save(add(303L, 2), memo(12L, "표 미리 사기"),
                new ScheduleSaveRequest.Change(Type.DELETE, 11L, null, null, null, null, null, null, null));

        // 새 방문 901 + 메모를 고친 12 + 지운 11 (지운 방문은 점 없이 알림함에만). 바꾼 사람(나)은 A가 받는 사람에서 뺀다
        then(notificationService).should().notifyScheduleChanged(TRIP_ID, MEMBER_ID, Notification.TargetType.VISIT,
                List.of(901L, 12L, 11L));
    }

    @Test
    void 저장하지_못하면_일정_변경_알림도_남기지_않는다() {
        assertThatThrownBy(() -> save(add(999L, 1))).isInstanceOf(BusinessException.class); // 없는 후보

        then(notificationService).shouldHaveNoInteractions();
    }

    private static ScheduleSaveRequest.Change add(Long candidateId, int dayNo) {
        return new ScheduleSaveRequest.Change(Type.ADD, null, candidateId, dayNo, null, null, null, null, null);
    }

    private static ScheduleSaveRequest.Change memo(Long visitId, String content) {
        return new ScheduleSaveRequest.Change(Type.MEMO_SAVE, visitId, null, null, null, null, null, null, content);
    }

    private void givenVisits(Visit... visits) {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(visits));
    }

    @SuppressWarnings("unchecked")
    private List<Visit> savedVisits() {
        ArgumentCaptor<List<Visit>> captor = ArgumentCaptor.forClass(List.class);
        then(visitRepository).should().saveAll(captor.capture());
        return captor.getValue();
    }

    private static Visit visit(Long visitId, Long candidateId, int dayNo, String startTime, int stayMinutes) {
        Visit visit = Visit.create(TRIP_ID, candidateId, dayNo, startTime, stayMinutes);
        ReflectionTestUtils.setField(visit, "visitId", visitId);
        return visit;
    }

    private static TripCandidate kakao(Long candidateId, String category) {
        TripCandidate candidate = TripCandidate.kakao(TRIP_ID, "kakao-" + candidateId, "장소" + candidateId, "주소",
                new BigDecimal("37.5"), new BigDecimal("127.0"), category, MEMBER_ID, LocalDateTime.now());
        ReflectionTestUtils.setField(candidate, "candidateId", candidateId);
        return candidate;
    }

    private static TripCandidate google(Long candidateId, String placeId) {
        TripCandidate candidate = TripCandidate.google(TRIP_ID, placeId, new BigDecimal("35.6"), new BigDecimal("139.7"),
                MEMBER_ID, LocalDateTime.now());
        ReflectionTestUtils.setField(candidate, "candidateId", candidateId);
        return candidate;
    }

    private static PlaceResponse googlePlace(Category category) {
        return new PlaceResponse(PlaceResponse.Provider.GOOGLE, "ChIJsushi", category == null ? null : "스시집", null,
                null, null, category, category == null ? null : LocalDateTime.now());
    }
}
