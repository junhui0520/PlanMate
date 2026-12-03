package com.planmate.trip.service;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.dto.TripCreateRequest;
import com.planmate.trip.dto.TripCreateResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.service.ParticipantService;
import com.planmate.collab.service.SyncService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;

/**
 * TRP-01-01·03 여행 생성 규칙 확인. DB 없이 레포지토리·다른 서비스는 가짜(Mock)로 둔다.
 */
@ExtendWith(MockitoExtension.class)
class TripServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long CITY_ID = 1L;
    private static final Long NEW_TRIP_ID = 12L;
    private static final String REQUEST_KEY = "3f8c2a9e-1b47-4c6d-9a0e-5d2f7b8c1e34";

    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripDayRepository tripDayRepository;
    @Mock
    private CityService cityService;
    @Mock
    private DuplicateRequestChecker duplicateRequestChecker;

    @Mock
    private ParticipantService participantService;

    @Mock
    private SyncService syncService;

    @InjectMocks
    private TripService tripService;

    // 서울 도시 (테스트의 '오늘'도 서울 기준으로 맞춘다)
    private final City seoul = City.of(1835848L, "서울", "Seoul", "KR", "대한민국", "Asia/Seoul",
            new BigDecimal("37.5665000"), new BigDecimal("126.9780000"), 10349312L);
    private final LocalDate today = DateTimeUtil.todayIn("Asia/Seoul");

    @Test
    void 사일짜리_여행이면_여행_1개와_1일차부터_4일차까지_만든다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate start = today.plusDays(10);

        TripCreateResponse response = tripService.create(request("도쿄 여행", start, start.plusDays(3), 4), MEMBER_ID);

        // 만든 여행 번호를 돌려준다
        assertThat(response.tripId()).isEqualTo(NEW_TRIP_ID);

        // 일차 4개: 1일차 = 시작일, 4일차 = 종료일
        List<TripDay> days = savedDays();
        assertThat(days).hasSize(4);
        assertThat(days.get(0).getDayNo()).isEqualTo(1);
        assertThat(days.get(0).getDayDate()).isEqualTo(start);
        assertThat(days.get(3).getDayNo()).isEqualTo(4);
        assertThat(days.get(3).getDayDate()).isEqualTo(start.plusDays(3));
        assertThat(days).allMatch(day -> day.getTripId().equals(NEW_TRIP_ID));

        // 처리 성공을 기록한다 (더블 클릭 방지)
        then(duplicateRequestChecker).should().record(REQUEST_KEY, MEMBER_ID, NEW_TRIP_ID);
    }

    @Test
    void 새_여행은_활성_상태이고_입력한_인원을_그대로_저장한다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate start = today.plusDays(10);

        tripService.create(request("도쿄 여행", start, start.plusDays(1), 4), MEMBER_ID);

        Trip saved = savedTrip();
        assertThat(saved.getStatus()).isEqualTo(Trip.Status.ACTIVE);
        assertThat(saved.getTravelMode()).isEqualTo(Trip.TravelMode.TRANSIT_WALK);
        assertThat(saved.getPeopleCount()).isEqualTo(4);
        assertThat(saved.getCreatedBy()).isEqualTo(MEMBER_ID);
    }

    @Test
    void 당일치기도_만들_수_있고_일차는_1개다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate start = today.plusDays(10);

        tripService.create(request("당일치기", start, start, 1), MEMBER_ID);

        assertThat(savedDays()).hasSize(1);
    }

    @Test
    void 칠일까지는_만들_수_있다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate start = today.plusDays(10);

        tripService.create(request("일주일 여행", start, start.plusDays(6), 2), MEMBER_ID);

        assertThat(savedDays()).hasSize(7);
    }

    @Test
    void 팔일이면_여행_기간_초과_오류() {
        givenNewRequestAndCity();
        LocalDate start = today.plusDays(10);

        assertErrorCode(request("긴 여행", start, start.plusDays(7), 2), ErrorCode.TRIP_PERIOD_TOO_LONG);
        then(tripRepository).should(never()).saveAndFlush(any());
    }

    @Test
    void 종료일이_시작일보다_앞이면_날짜_순서_오류() {
        givenNewRequestAndCity();
        LocalDate start = today.plusDays(10);

        assertErrorCode(request("거꾸로 여행", start, start.minusDays(1), 2), ErrorCode.TRIP_END_DATE_BEFORE_START);
    }

    @Test
    void 시작일이_현지_어제면_시작일_범위_오류() {
        givenNewRequestAndCity();
        LocalDate yesterday = today.minusDays(1);

        assertErrorCode(request("지난 여행", yesterday, yesterday, 1), ErrorCode.TRIP_START_DATE_OUT_OF_RANGE);
    }

    @Test
    void 시작일이_현지_오늘이면_만들_수_있다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();

        tripService.create(request("오늘 출발", today, today, 1), MEMBER_ID);

        assertThat(savedTrip().getStartDate()).isEqualTo(today);
    }

    @Test
    void 시작일이_1년_후_다음날이면_시작일_범위_오류() {
        givenNewRequestAndCity();
        LocalDate tooFar = today.plusYears(1).plusDays(1);

        assertErrorCode(request("먼 여행", tooFar, tooFar, 1), ErrorCode.TRIP_START_DATE_OUT_OF_RANGE);
    }

    @Test
    void 시작일이_딱_1년_후면_만들_수_있다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate oneYearLater = today.plusYears(1);

        tripService.create(request("1년 후 여행", oneYearLater, oneYearLater, 1), MEMBER_ID);

        assertThat(savedTrip().getStartDate()).isEqualTo(oneYearLater);
    }

    @Test
    void 제목의_줄바꿈_탭은_공백_1칸으로_바꾸고_앞뒤_공백은_지운다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate start = today.plusDays(10);

        tripService.create(request("  도쿄\n\n\t여행  ", start, start, 1), MEMBER_ID);

        assertThat(savedTrip().getTitle()).isEqualTo("도쿄 여행");
    }

    @Test
    void 같은_요청_식별값을_이미_처리했으면_새로_만들지_않고_그때_만든_여행을_돌려준다() {
        // 이미 처리한 기록이 있다: 그때 만든 여행은 12번
        given(duplicateRequestChecker.findProcessed(REQUEST_KEY, MEMBER_ID))
                .willReturn(Optional.of(RequestLog.success(REQUEST_KEY, MEMBER_ID, NEW_TRIP_ID)));
        LocalDate start = today.plusDays(10);

        TripCreateResponse response = tripService.create(request("도쿄 여행", start, start, 1), MEMBER_ID);

        assertThat(response.tripId()).isEqualTo(NEW_TRIP_ID);
        then(tripRepository).should(never()).saveAndFlush(any());
        then(tripDayRepository).should(never()).saveAllAndFlush(anyList());
    }

    @Test
    void 회원_행을_먼저_잠그고_같은_요청인지_본_뒤_만든_사람을_소유자로_등록한다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        LocalDate start = today.plusDays(10);

        tripService.create(request("도쿄 여행", start, start, 1), MEMBER_ID);

        // 순서: 잠금 -> 같은 요청 확인 -> 여행 저장 -> 소유자 등록 -> 처리 기록
        InOrder order = inOrder(participantService, duplicateRequestChecker, tripRepository);
        order.verify(participantService).lockForTripCount(MEMBER_ID);
        order.verify(duplicateRequestChecker).findProcessed(REQUEST_KEY, MEMBER_ID);
        order.verify(tripRepository).saveAndFlush(any(Trip.class));
        order.verify(participantService).addOwner(NEW_TRIP_ID, MEMBER_ID);
        order.verify(duplicateRequestChecker).record(REQUEST_KEY, MEMBER_ID, NEW_TRIP_ID);
    }

    @Test
    void 같은_요청을_이미_처리했으면_소유자를_다시_등록하지_않는다() {
        given(duplicateRequestChecker.findProcessed(REQUEST_KEY, MEMBER_ID))
                .willReturn(Optional.of(RequestLog.success(REQUEST_KEY, MEMBER_ID, NEW_TRIP_ID)));
        LocalDate start = today.plusDays(10);

        tripService.create(request("도쿄 여행", start, start, 1), MEMBER_ID);

        then(participantService).should().lockForTripCount(MEMBER_ID); // 기다렸다가 기록을 본다
        then(participantService).should(never()).addOwner(any(), any());
    }

    @Test
    void 참여_중인_활성_여행이_3개면_여행_개수_초과_오류() {
        givenNewRequestAndCity();
        // 내 여행 4개(휴지통 1개 포함) 중 활성은 3개
        given(participantService.findMyTripRoles(MEMBER_ID)).willReturn(Map.of(
                1L, Role.OWNER, 2L, Role.EDITOR, 3L, Role.VIEWER, 4L, Role.OWNER));
        given(tripRepository.countByTripIdInAndStatus(Set.of(1L, 2L, 3L, 4L), Trip.Status.ACTIVE)).willReturn(3L);
        LocalDate start = today.plusDays(10);

        assertErrorCode(request("네 번째 여행", start, start, 1), ErrorCode.TRIP_LIMIT_EXCEEDED);
        then(tripRepository).should(never()).saveAndFlush(any());
        then(participantService).should(never()).addOwner(any(), any());
    }

    @Test
    void 활성_여행이_2개면_만들_수_있다() {
        givenNewRequestAndCity();
        givenTripSaveReturnsId();
        given(participantService.findMyTripRoles(MEMBER_ID)).willReturn(Map.of(1L, Role.OWNER, 2L, Role.EDITOR));
        given(tripRepository.countByTripIdInAndStatus(Set.of(1L, 2L), Trip.Status.ACTIVE)).willReturn(2L);
        LocalDate start = today.plusDays(10);

        TripCreateResponse response = tripService.create(request("세 번째 여행", start, start, 1), MEMBER_ID);

        assertThat(response.tripId()).isEqualTo(NEW_TRIP_ID);
    }

    @Test
    void 탈퇴_처리_중인_회원이면_잠글_때_오류가_나고_만들지_않는다() {
        willThrow(new BusinessException(ErrorCode.ACCOUNT_UNAVAILABLE))
                .given(participantService).lockForTripCount(MEMBER_ID);
        LocalDate start = today.plusDays(10);

        assertErrorCode(request("도쿄 여행", start, start, 1), ErrorCode.ACCOUNT_UNAVAILABLE);
        then(duplicateRequestChecker).should(never()).findProcessed(any(), any());
        then(tripRepository).should(never()).saveAndFlush(any());
    }

    @Test
    void 기본_정보는_인원_날짜_도시_나라_코드를_돌려준다() {
        Trip trip = Trip.create("서울 여행", CITY_ID, LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 12), 4, MEMBER_ID);
        given(tripRepository.findById(NEW_TRIP_ID)).willReturn(Optional.of(trip));
        given(cityService.getCity(CITY_ID)).willReturn(seoul);

        Optional<TripBasicInfo> info = tripService.findBasicInfo(NEW_TRIP_ID);

        assertThat(info).isPresent();
        assertThat(info.get().peopleCount()).isEqualTo(4);
        assertThat(info.get().startDate()).isEqualTo(LocalDate.of(2027, 1, 10));
        assertThat(info.get().endDate()).isEqualTo(LocalDate.of(2027, 1, 12));
        assertThat(info.get().countryCode()).isEqualTo("KR");
    }

    @Test
    void 없는_여행의_기본_정보는_빈_값() {
        given(tripRepository.findById(99L)).willReturn(Optional.empty());

        assertThat(tripService.findBasicInfo(99L)).isEmpty();
    }

    @Test
    void 여행_제목은_휴지통_여행까지_ID별로_돌려주고_없는_여행은_뺀다() {
        Trip active = Trip.create("서울 여행", CITY_ID, LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 12), 4, MEMBER_ID);
        ReflectionTestUtils.setField(active, "tripId", 1L);
        Trip trashed = Trip.create("부산 여행", CITY_ID, LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 2), 2, MEMBER_ID);
        ReflectionTestUtils.setField(trashed, "tripId", 2L);
        trashed.moveToTrash(LocalDateTime.of(2026, 12, 1, 10, 0), MEMBER_ID);
        // 3번은 영구 삭제돼서 DB에 없음
        given(tripRepository.findAllById(Set.of(1L, 2L, 3L))).willReturn(List.of(active, trashed));

        Map<Long, String> titles = tripService.findTitles(List.of(1L, 2L, 3L, 1L));

        assertThat(titles).containsExactlyInAnyOrderEntriesOf(Map.of(1L, "서울 여행", 2L, "부산 여행"));
    }

    @Test
    void 여행_ID가_없으면_조회하지_않고_빈_값() {
        assertThat(tripService.findTitles(List.of())).isEmpty();
        then(tripRepository).should(never()).findAllById(any());
    }

    // ===== 도우미 =====

    // 처음 보는 요청 식별값 + 서울 도시
    private void givenNewRequestAndCity() {
        given(duplicateRequestChecker.findProcessed(REQUEST_KEY, MEMBER_ID)).willReturn(Optional.empty());
        given(cityService.getCity(CITY_ID)).willReturn(seoul);
    }

    // 여행을 저장하면 시퀀스가 12번을 준 것처럼 만든다
    private void givenTripSaveReturnsId() {
        given(tripRepository.saveAndFlush(any(Trip.class))).willAnswer(invocation -> {
            Trip trip = invocation.getArgument(0);
            ReflectionTestUtils.setField(trip, "tripId", NEW_TRIP_ID);
            return trip;
        });
    }

    private TripCreateRequest request(String title, LocalDate start, LocalDate end, int peopleCount) {
        return new TripCreateRequest(REQUEST_KEY, title, CITY_ID, start, end, peopleCount);
    }

    // 서비스가 저장하려고 넘긴 여행 꺼내 보기
    private Trip savedTrip() {
        ArgumentCaptor<Trip> captor = ArgumentCaptor.forClass(Trip.class);
        then(tripRepository).should().saveAndFlush(captor.capture());
        return captor.getValue();
    }

    // 서비스가 저장하려고 넘긴 일차 목록 꺼내 보기
    @SuppressWarnings("unchecked")
    private List<TripDay> savedDays() {
        ArgumentCaptor<List<TripDay>> captor = ArgumentCaptor.forClass(List.class);
        then(tripDayRepository).should().saveAllAndFlush(captor.capture());
        return captor.getValue();
    }

    private void assertErrorCode(TripCreateRequest request, ErrorCode expected) {
        assertThatThrownBy(() -> tripService.create(request, MEMBER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}