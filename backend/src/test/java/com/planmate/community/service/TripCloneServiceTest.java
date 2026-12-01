package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.community.dto.CloneRequest;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.schedule.dto.CandidateAddRequest;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.service.CandidateService;
import com.planmate.schedule.service.ScheduleSaveService;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.dto.TripCreateRequest;
import com.planmate.trip.dto.TripCreateResponse;
import com.planmate.trip.dto.TripCreationCheckResponse;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripService;

/**
 * PUB-07-01·02 내 여행으로 복제 서버 확인. DB·A 체커·B 여행·시간표·공동 후보·일정 저장·같은 요청 확인은 가짜(Mock)로 둔다.
 * 한 트랜잭션으로 되돌리는 것은 스프링이 하므로, 여기서는 실패가 복제 실패 문구로 나가는지까지 본다.
 */
class TripCloneServiceTest {

    private static final Long ME = 1L;
    private static final Long POST = 10L;
    private static final Long SOURCE_TRIP = 50L;
    private static final String KEY = "3f8c2a9e-1b47-4c6d-9a0e-5d2f7b8c1e34";

    private PublicPostRepository posts;
    private PublicPostQueryService query;
    private AccountStatusChecker account;
    private DuplicateRequestChecker duplicate;
    private TripService tripService;
    private PublicPost post;
    private PublicScheduleReader scheduleReader;
    private CandidateService candidates;
    private ScheduleSaveService scheduleSave;
    private TripCloneService service;

    @BeforeEach
    void setUp() {
        posts = mock(PublicPostRepository.class);
        query = mock(PublicPostQueryService.class);
        account = mock(AccountStatusChecker.class);
        duplicate = mock(DuplicateRequestChecker.class);
        tripService = mock(TripService.class);
        when(account.requireLoginMemberId()).thenReturn(ME);
        post = BeanUtils.instantiateClass(PublicPost.class);
        ReflectionTestUtils.setField(post, "postId", POST);
        ReflectionTestUtils.setField(post, "tripId", SOURCE_TRIP);
        ReflectionTestUtils.setField(post, "postTitle", "도쿄 3박 4일 가족여행");
        when(posts.findById(POST)).thenReturn(Optional.of(post));
        when(query.isVisible(post)).thenReturn(true);
        // 원래 여행: 도쿄(도시 3번) 3박 4일 (11/20~11/23), 이동수단 자동차
        when(tripService.findBasicInfo(SOURCE_TRIP)).thenReturn(Optional.of(source(3L, "CAR")));
        when(tripService.create(any(TripCreateRequest.class), eq(ME), any(Trip.TravelMode.class)))
                .thenReturn(new TripCreateResponse(77L));
        // 원래 여행 시간표: 1일차 [A 09:00 60분, B 11:00 90분], 2일차 [A 10:00 30분] (A는 같은 장소 두 번)
        scheduleReader = mock(PublicScheduleReader.class);
        when(scheduleReader.readTimetable(SOURCE_TRIP)).thenReturn(new TimetableResponse(SOURCE_TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of(visit(1L, "09:00", 60, "A"), visit(2L, "11:00", 90, "B"))),
                new TimetableResponse.Day(2, LocalDate.of(2026, 11, 21), List.of(visit(3L, "10:00", 30, "A"))),
                new TimetableResponse.Day(3, LocalDate.of(2026, 11, 22), List.of()),
                new TimetableResponse.Day(4, LocalDate.of(2026, 11, 23), List.of()))));
        candidates = mock(CandidateService.class);
        when(candidates.add(eq(77L), eq(ME), any(CandidateAddRequest.class))).thenAnswer(inv -> {
            CandidateAddRequest r = inv.getArgument(2);
            long id = "A".equals(r.placeId()) ? 501L : 502L; // 새 여행의 후보 ID
            return new CandidateResponse(id, r.provider(), r.placeId(), null, null, r.lat(), r.lng(), null, false, ME, false);
        });
        scheduleSave = mock(ScheduleSaveService.class);
        service = new TripCloneService(posts, query, account, duplicate, tripService, scheduleReader, candidates, scheduleSave);
    }

    // 원래 여행의 방문 (구글 장소, 메모·고정·필수 방문 있음 → 복사하지 않아야 함)
    private static TimetableResponse.VisitItem visit(Long visitId, String start, int stay, String placeId) {
        return new TimetableResponse.VisitItem(visitId, visitId + 100, start, stay, Visit.PinType.TIME, 3,
                new TimetableResponse.Place(PlaceResponse.Provider.GOOGLE, placeId, null, null,
                        new BigDecimal("35.6"), new BigDecimal("139.7"), null, true),
                new TimetableResponse.Memo("비밀 메모", 9L, null, 1));
    }

    private static TripBasicInfo source(Long cityId, String travelMode) {
        return new TripBasicInfo(4, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 23), "JP",
                cityId, "도쿄", "GOOGLE", travelMode);
    }

    private static CloneRequest clone(LocalDate start, Integer people) {
        return new CloneRequest(KEY, start, people);
    }

    private static void assertError(ErrorCode expected, Executable action) {
        BusinessException e = assertThrows(BusinessException.class, action);
        assertEquals(expected, e.getErrorCode());
    }

    // ---- PUB-07-01 복제 창 ----

    @Test
    void 복제_창을_열면_내_여행_n_3() {
        when(tripService.checkCreatable(ME)).thenReturn(new TripCreationCheckResponse(2, 3));

        var r = service.checkClonable(POST);

        assertEquals(2, r.activeTripCount());
        assertEquals(3, r.maxTripCount());
    }

    @Test
    void 이미_3개면_B_문구로_거절() {
        when(tripService.checkCreatable(ME)).thenThrow(new BusinessException(ErrorCode.TRIP_LIMIT_EXCEEDED));

        assertError(ErrorCode.TRIP_LIMIT_EXCEEDED, () -> service.checkClonable(POST));
    }

    @Test
    void 이용_제한_회원은_복제_창도_실행도_불가() {
        doThrow(new BusinessException(ErrorCode.CLONE_RESTRICTED)).when(account).requireCommunityWritable(ME, ErrorCode.CLONE_RESTRICTED);

        assertError(ErrorCode.CLONE_RESTRICTED, () -> service.checkClonable(POST));
        assertError(ErrorCode.CLONE_RESTRICTED, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));
        verify(tripService, never()).create(any(), anyLong(), any());
        assertEquals("이용 제한 중에는 복제할 수 없어요.", ErrorCode.CLONE_RESTRICTED.getMessage());
    }

    @Test
    void 볼_수_없는_게시물은_복제할_수_없다() {
        when(query.isVisible(post)).thenReturn(false);

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.checkClonable(POST));
        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));
        verify(tripService, never()).create(any(), anyLong(), any());
    }

    // ---- PUB-07-02 복제 실행 ----

    @Test
    void 종료일은_시작일_더하기_공개본_일수_빼기_1() {
        TripBasicInfo fourDays = new TripBasicInfo(4, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 23), "JP");
        TripBasicInfo dayTrip = new TripBasicInfo(2, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 20), "KR");

        assertEquals(LocalDate.of(2026, 12, 4), TripCloneService.endDate(LocalDate.of(2026, 12, 1), fourDays));
        assertEquals(LocalDate.of(2026, 12, 31), TripCloneService.endDate(LocalDate.of(2026, 12, 31), dayTrip));
        assertEquals(LocalDate.of(2027, 1, 3), TripCloneService.endDate(LocalDate.of(2026, 12, 31), fourDays)); // 해 넘김
    }

    @Test
    void B의_여행_생성을_공개용_제목_공개본_도시_이동수단_새_날짜_인원으로_부른다() {
        var r = service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2));

        ArgumentCaptor<TripCreateRequest> captor = ArgumentCaptor.forClass(TripCreateRequest.class);
        verify(tripService).create(captor.capture(), eq(ME), eq(Trip.TravelMode.CAR)); // 이동수단 공개본 그대로
        TripCreateRequest sent = captor.getValue();
        assertEquals("도쿄 3박 4일 가족여행", sent.title()); // 공개용 제목 그대로
        assertEquals(3L, sent.cityId()); // 공개본 도시 그대로
        assertEquals(LocalDate.of(2026, 12, 1), sent.startDate());
        assertEquals(LocalDate.of(2026, 12, 4), sent.endDate());
        assertEquals(2, sent.peopleCount());
        assertEquals(KEY, sent.requestKey()); // 같은 요청 식별값을 B에도 넘김
        assertEquals(77L, r.tripId());
    }

    @Test
    void 같은_요청을_다시_보내면_이전에_만든_여행을_그대로_돌려준다() {
        when(duplicate.findProcessed(KEY, ME)).thenReturn(Optional.of(RequestLog.success(KEY, ME, 77L)));

        assertEquals(77L, service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)).tripId());
        verify(tripService, never()).create(any(), anyLong(), any());
    }

    @Test
    void 날짜_범위_3개_제한은_B가_거절하면_그대로_나간다() {
        when(tripService.create(any(TripCreateRequest.class), eq(ME), any(Trip.TravelMode.class)))
                .thenThrow(new BusinessException(ErrorCode.TRIP_START_DATE_OUT_OF_RANGE));

        assertError(ErrorCode.TRIP_START_DATE_OUT_OF_RANGE, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2020, 1, 1), 2)));
    }

    @Test
    void 인원이_1_20_밖이거나_시작일이_없으면_INVALID_INPUT() {
        assertError(ErrorCode.INVALID_INPUT, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 0)));
        assertError(ErrorCode.INVALID_INPUT, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 21)));
        assertError(ErrorCode.INVALID_INPUT, () -> service.cloneToMyTrip(POST, clone(null, 2)));
        verify(tripService, never()).create(any(), anyLong(), any());
    }

    @Test
    void 원래_여행_도시_ID나_이동수단이_비어_있으면_복제_실패() {
        when(tripService.findBasicInfo(SOURCE_TRIP)).thenReturn(Optional.of(source(null, "CAR")));
        assertError(ErrorCode.CLONE_FAILED, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));

        when(tripService.findBasicInfo(SOURCE_TRIP)).thenReturn(Optional.of(source(3L, null)));
        assertError(ErrorCode.CLONE_FAILED, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));
        verify(tripService, never()).create(any(), anyLong(), any());
    }

    @Test
    void 이동수단_글자를_B_값으로_바꾼다() {
        assertEquals(Trip.TravelMode.TRANSIT_WALK, TripCloneService.travelMode("TRANSIT_WALK"));
        assertEquals(Trip.TravelMode.CAR, TripCloneService.travelMode("CAR"));
        assertNull(TripCloneService.travelMode("BIKE"));
        assertNull(TripCloneService.travelMode(null));
    }

    // ---- PUB-07-02 일정 복사 (B 공동 후보 추가 + 일정 저장) ----

    @Test
    void 장소는_같은_장소당_후보_1개로_추가하고_방문은_같은_일차_시간_체류로_한번에_추가한다() {
        service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2));

        ArgumentCaptor<CandidateAddRequest> added = ArgumentCaptor.forClass(CandidateAddRequest.class);
        verify(candidates, times(2)).add(eq(77L), eq(ME), added.capture()); // A·B 두 장소만 (A 두 번 방문)
        assertEquals("A", added.getAllValues().get(0).placeId());
        assertEquals(PlaceResponse.Provider.GOOGLE, added.getAllValues().get(0).provider());
        assertEquals(new BigDecimal("35.6"), added.getAllValues().get(0).lat());
        assertEquals("B", added.getAllValues().get(1).placeId());

        ArgumentCaptor<ScheduleSaveRequest> saved = ArgumentCaptor.forClass(ScheduleSaveRequest.class);
        verify(scheduleSave).save(eq(77L), eq(ME), saved.capture());
        List<ScheduleSaveRequest.Change> changes = saved.getValue().changes();
        assertEquals(3, changes.size());
        assertChange(changes.get(0), 501L, 1, "09:00", 60);
        assertChange(changes.get(1), 502L, 1, "11:00", 90);
        assertChange(changes.get(2), 501L, 2, "10:00", 30); // 같은 장소는 같은 후보
    }

    private static void assertChange(ScheduleSaveRequest.Change c, Long candidateId, int dayNo, String start, int stay) {
        assertEquals(ScheduleSaveRequest.Change.Type.ADD, c.type());
        assertEquals(candidateId, c.candidateId());
        assertEquals(dayNo, c.dayNo());
        assertEquals(start, c.startTime());
        assertEquals(stay, c.stayMinutes());
        assertNull(c.pinType()); // 고정 복사 안 함
        assertNull(c.content()); // 메모 복사 안 함
    }

    @Test
    void 일정_저장_요청_식별값은_복제_식별값과_다르고_늘_같다() {
        service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2));

        ArgumentCaptor<ScheduleSaveRequest> saved = ArgumentCaptor.forClass(ScheduleSaveRequest.class);
        verify(scheduleSave).save(eq(77L), eq(ME), saved.capture());
        String key = saved.getValue().requestKey();
        assertNotEquals(KEY, key); // 같은 값이면 B 일정 저장이 "이미 처리한 요청"으로 보고 저장하지 않음
        assertEquals(TripCloneService.scheduleRequestKey(KEY), key);
        assertEquals(36, key.length());
    }

    @Test
    void 후보_추가나_일정_저장이_실패하면_복제_실패_문구() {
        when(candidates.add(eq(77L), eq(ME), any(CandidateAddRequest.class)))
                .thenThrow(new BusinessException(ErrorCode.CANDIDATE_LIMIT_EXCEEDED));
        assertError(ErrorCode.CLONE_FAILED, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));
        verify(scheduleSave, never()).save(any(), any(), any());

        when(candidates.add(eq(77L), eq(ME), any(CandidateAddRequest.class)))
                .thenReturn(new CandidateResponse(501L, PlaceResponse.Provider.GOOGLE, "A", null, null, null, null, null, false, ME, false));
        when(scheduleSave.save(eq(77L), eq(ME), any(ScheduleSaveRequest.class)))
                .thenThrow(new BusinessException(ErrorCode.SCHEDULE_INVALID));
        assertError(ErrorCode.CLONE_FAILED, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));
        assertEquals("여행을 복제하지 못했어요. 다시 시도해 주세요.", ErrorCode.CLONE_FAILED.getMessage());
    }

    @Test
    void 원래_여행에_방문_일정이_없으면_여행을_만들지_않고_복제_실패() {
        when(scheduleReader.readTimetable(SOURCE_TRIP)).thenReturn(new TimetableResponse(SOURCE_TRIP,
                List.of(new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of()))));

        assertError(ErrorCode.CLONE_FAILED, () -> service.cloneToMyTrip(POST, clone(LocalDate.of(2026, 12, 1), 2)));
        verify(tripService, never()).create(any(), anyLong(), any());
    }
}
