package com.planmate.schedule.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.service.MemberService;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.service.NotificationService;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.route.service.RouteService;
import com.planmate.schedule.dto.ChangedMarksResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.entity.VisitMemo;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitMemoRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.CityRepository;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * SCH-01-01 시간표 + 구간 이동시간(C RouteService 연결, RTE-02-01) 확인.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ScheduleServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;

    @Mock
    private VisitRepository visitRepository;
    @Mock
    private VisitMemoRepository visitMemoRepository;
    @Mock
    private TripCandidateRepository tripCandidateRepository;
    @Mock
    private TripDayRepository tripDayRepository;
    @Mock
    private TripRepository tripRepository;
    @Mock
    private CityRepository cityRepository;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private RouteService routeService;
    @Mock
    private MemberService memberService;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private ScheduleService scheduleService;

    private final TripCandidate tower = kakao(301L, "37.5512", "126.9882");
    private final TripCandidate palace = kakao(302L, "37.5796", "126.9770");
    private final TripCandidate market = kakao(303L, "37.5700", "126.9996");

    @BeforeEach
    void setUp() {
        Trip trip = Trip.create("서울 여행", 1L, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 21), 2, MEMBER_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip)); // 기본 이동수단 = 대중교통
        given(tripDayRepository.findByTripIdOrderByDayNoAsc(TRIP_ID)).willReturn(List.of(
                TripDay.of(TRIP_ID, 1, LocalDate.of(2026, 12, 20)),
                TripDay.of(TRIP_ID, 2, LocalDate.of(2026, 12, 21))));
        given(tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(TRIP_ID)).willReturn(List.of(market, palace, tower));
        given(visitMemoRepository.findByVisitIdIn(anyList())).willReturn(List.of());
        givenCity(City.MapProvider.KAKAO, "Asia/Seoul"); // 여행 도시 ID 1 = 국내
    }

    @Test
    void 같은_날_앞_방문에서_다음_방문까지_구간을_만들어_C에_넘긴다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 90),
                visit(502L, 302L, 1, "12:00", 60),
                visit(503L, 303L, 1, "23:00", 120), // 마지막: 다음 구간 없음
                visit(504L, 301L, 2, "09:00", 60))); // 2일차 방문 1개: 구간 없음

        scheduleService.read(TRIP_ID);

        List<SegmentRequest> requests = requested();
        assertThat(requests).extracting(SegmentRequest::fromVisitId, SegmentRequest::toVisitId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(501L, 502L), org.assertj.core.groups.Tuple.tuple(502L, 503L));
        SegmentRequest first = requests.getFirst();
        assertThat(first.from().provider()).isEqualTo(PlaceResponse.Provider.KAKAO);
        assertThat(first.from().placeId()).isEqualTo("kakao-301");
        assertThat(first.to().lat()).isEqualByComparingTo("37.5796");
        // 출발 일시 = 그날 날짜 + 방문시간 + 체류시간
        assertThat(first.departAt()).isEqualTo(LocalDateTime.of(2026, 12, 20, 11, 30));
        // 저장한 순서로 같은 목록을 다시 넘겨 결과·'경로 확인 중'을 받는다
        then(routeService).should().getSegments(Trip.TravelMode.TRANSIT_WALK, requests);
    }

    @Test
    void 자정을_넘는_방문의_다음_구간은_다음_날_출발() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "23:00", 120),
                visit(502L, 302L, 1, "23:30", 30)));

        scheduleService.read(TRIP_ID);

        assertThat(requested().getFirst().departAt()).isEqualTo(LocalDateTime.of(2026, 12, 21, 1, 0));
    }

    @Test
    void 받은_구간을_일차별로_나눠_담는다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60),
                visit(503L, 303L, 2, "10:00", 60),
                visit(504L, 301L, 2, "12:00", 60),
                visit(505L, 302L, 2, "14:00", 60)));
        given(routeService.getSegments(eq(Trip.TravelMode.TRANSIT_WALK), anyList())).willReturn(List.of(
                segment(501L, 502L), segment(503L, 504L), segment(504L, 505L)));

        TimetableResponse res = scheduleService.read(TRIP_ID);

        assertThat(res.days().get(0).segments()).extracting(RouteSegmentResponse::fromVisitId).containsExactly(501L);
        assertThat(res.days().get(1).segments()).extracting(RouteSegmentResponse::fromVisitId).containsExactly(503L, 504L);
    }

    @Test
    void 공개_화면용은_조회를_시작하지_않고_저장된_구간만_읽는다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));
        given(routeService.getSegments(eq(Trip.TravelMode.TRANSIT_WALK), anyList())).willReturn(List.of(segment(501L, 502L)));

        TimetableResponse res = scheduleService.readStored(TRIP_ID);

        assertThat(res.days().get(0).segments()).extracting(RouteSegmentResponse::fromVisitId).containsExactly(501L);
        then(routeService).should(never()).requestSegments(any(), any(), anyList());
    }

    @Test
    void 방문이_하나_이하면_C를_부르지_않는다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID))
                .willReturn(List.of(visit(501L, 301L, 1, "10:00", 60)));

        TimetableResponse res = scheduleService.read(TRIP_ID);

        assertThat(res.days().get(0).segments()).isEmpty();
        then(routeService).should(never()).requestSegments(any(), any(), anyList());
    }

    @Test
    void 다시_조회는_그_방문에서_다음_방문까지_구간을_C에_넘긴다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));
        RouteSegmentResponse checking = segment(501L, 502L);
        given(routeService.refresh(eq(TRIP_ID), eq(MEMBER_ID), eq(Trip.TravelMode.TRANSIT_WALK), any())).willReturn(checking);

        RouteSegmentResponse res = scheduleService.refreshSegment(TRIP_ID, MEMBER_ID, 501L);

        assertThat(res).isSameAs(checking);
        ArgumentCaptor<SegmentRequest> captor = ArgumentCaptor.forClass(SegmentRequest.class);
        then(routeService).should().refresh(eq(TRIP_ID), eq(MEMBER_ID), eq(Trip.TravelMode.TRANSIT_WALK), captor.capture());
        assertThat(captor.getValue().toVisitId()).isEqualTo(502L);
        then(tripAccessChecker).should().requireEditor(TRIP_ID, MEMBER_ID);
    }

    @Test
    void 그날_마지막_방문이거나_지워진_방문이면_다시_조회할_구간이_없다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));

        assertThatThrownBy(() -> scheduleService.refreshSegment(TRIP_ID, MEMBER_ID, 502L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        then(routeService).should(never()).refresh(any(), any(), any(), any());
    }

    @Test
    void 이동수단을_바꾸면_여행_전체_구간을_넘긴다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60),
                visit(503L, 303L, 2, "10:00", 60),
                visit(504L, 301L, 2, "12:00", 60)));

        scheduleService.requestAllSegments(TRIP_ID);

        assertThat(requested()).hasSize(2);
        then(routeService).should(never()).getSegments(any(), anyList());
    }

    @Test
    void 구간에_도시_시간대를_넣는다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));

        scheduleService.read(TRIP_ID);

        assertThat(requested().getFirst().timezone()).isEqualTo("Asia/Seoul");
    }

    @Test
    void 해외_여행은_보고_있는_일차_구간만_보기용으로_받아_넣는다() {
        givenCity(City.MapProvider.GOOGLE, "Asia/Tokyo");
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60),
                visit(503L, 303L, 2, "10:00", 60),
                visit(504L, 301L, 2, "12:00", 60),
                visit(505L, 302L, 2, "14:00", 60)));
        given(routeService.getSegments(eq(Trip.TravelMode.TRANSIT_WALK), anyList())).willReturn(List.of(
                segment(501L, 502L), segment(503L, 504L), segment(504L, 505L)));
        RouteSegmentResponse view1 = segment(503L, 504L);
        RouteSegmentResponse view2 = segment(504L, 505L);
        given(routeService.getSegmentsForView(eq(Trip.TravelMode.TRANSIT_WALK), anyList())).willReturn(List.of(view1, view2));

        TimetableResponse res = scheduleService.getSchedule(TRIP_ID, MEMBER_ID, 2);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SegmentRequest>> captor = ArgumentCaptor.forClass(List.class);
        then(routeService).should().getSegmentsForView(eq(Trip.TravelMode.TRANSIT_WALK), captor.capture());
        // 2일차 구간 2개만 넘기고, 시간대도 같이 넘긴다
        assertThat(captor.getValue()).extracting(SegmentRequest::fromVisitId).containsExactly(503L, 504L);
        assertThat(captor.getValue()).extracting(SegmentRequest::timezone).containsOnly("Asia/Tokyo");
        assertThat(res.days().get(1).segments()).containsExactly(view1, view2);
        assertThat(res.days().get(0).segments()).extracting(RouteSegmentResponse::fromVisitId).containsExactly(501L);
        then(tripAccessChecker).should().requireParticipant(TRIP_ID, MEMBER_ID);
    }

    @Test
    void 해외_여행이어도_보고_있는_일차가_없으면_구글을_부르지_않는다() {
        givenCity(City.MapProvider.GOOGLE, "Asia/Tokyo");
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));

        scheduleService.read(TRIP_ID); // 일정 저장 응답
        scheduleService.readStored(TRIP_ID); // 공개 화면
        scheduleService.getSchedule(TRIP_ID, MEMBER_ID, 2); // 2일차는 구간 없음

        then(routeService).should(never()).getSegmentsForView(any(), anyList());
    }

    @Test
    void 국내_여행은_보고_있는_일차가_있어도_보기용을_부르지_않는다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));

        scheduleService.getSchedule(TRIP_ID, MEMBER_ID, 1);

        then(routeService).should(never()).getSegmentsForView(any(), anyList());
        then(routeService).should().getSegments(eq(Trip.TravelMode.TRANSIT_WALK), anyList());
    }

    @Test
    void 메모에_마지막_수정자_닉네임을_넣고_탈퇴한_수정자는_비운다() {
        given(visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(TRIP_ID)).willReturn(List.of(
                visit(501L, 301L, 1, "10:00", 60),
                visit(502L, 302L, 1, "12:00", 60)));
        // 가짜 메모를 먼저 만든다 (given(...) 안에서 만들면 Mockito 설정이 겹쳐서 오류)
        List<VisitMemo> memos = List.of(memo(501L, MEMBER_ID), memo(502L, 9L));
        given(visitMemoRepository.findByVisitIdIn(anyList())).willReturn(memos);
        given(memberService.findNicknames(anyList())).willReturn(Map.of(MEMBER_ID, "지은"));

        TimetableResponse res = scheduleService.read(TRIP_ID);

        assertThat(res.days().get(0).visits()).extracting(v -> v.memo().updatedByNickname())
                .containsExactly("지은", null); // null -> 화면 "탈퇴한 회원"
    }

    @Test
    void 안_읽은_일정_변경_알림을_방문과_후보로_나눠_점_찍을_ID를_준다() {
        given(notificationService.findUnreadScheduleChanges(MEMBER_ID, TRIP_ID)).willReturn(List.of(
                new NotificationService.UnreadTarget(Notification.TargetType.VISIT, 502L),
                new NotificationService.UnreadTarget(Notification.TargetType.CANDIDATE, 301L),
                new NotificationService.UnreadTarget(Notification.TargetType.VISIT, 502L))); // 같은 방문 알림 2개

        ChangedMarksResponse res = scheduleService.getChangedMarks(TRIP_ID, MEMBER_ID);

        assertThat(res.visitIds()).containsExactly(502L);
        assertThat(res.candidateIds()).containsExactly(301L);
        then(tripAccessChecker).should().requireParticipant(TRIP_ID, MEMBER_ID);
    }

    // ===== 도우미 =====

    @SuppressWarnings("unchecked")
    private List<SegmentRequest> requested() {
        ArgumentCaptor<List<SegmentRequest>> captor = ArgumentCaptor.forClass(List.class);
        then(routeService).should().requestSegments(eq(TRIP_ID), eq(Trip.TravelMode.TRANSIT_WALK), captor.capture());
        return new ArrayList<>(captor.getValue());
    }

    // CITY 모양이 바뀌어도(GeoNames) 시험이 깨지지 않도록 가짜 도시를 쓴다
    private void givenCity(City.MapProvider provider, String timezone) {
        City city = mock(City.class);
        given(city.getMapProvider()).willReturn(provider);
        given(city.getTimezone()).willReturn(timezone);
        given(cityRepository.findById(1L)).willReturn(Optional.of(city));
    }

    private static VisitMemo memo(Long visitId, Long updatedBy) {
        VisitMemo memo = mock(VisitMemo.class);
        given(memo.getVisitId()).willReturn(visitId);
        given(memo.getContent()).willReturn("메모 " + visitId);
        given(memo.getUpdatedBy()).willReturn(updatedBy);
        given(memo.getVersion()).willReturn(0);
        return memo;
    }

    private static Visit visit(Long visitId, Long candidateId, int dayNo, String startTime, int stayMinutes) {
        Visit visit = Visit.create(TRIP_ID, candidateId, dayNo, startTime, stayMinutes);
        ReflectionTestUtils.setField(visit, "visitId", visitId);
        return visit;
    }

    private static TripCandidate kakao(Long candidateId, String lat, String lng) {
        TripCandidate candidate = TripCandidate.kakao(TRIP_ID, "kakao-" + candidateId, "장소" + candidateId, "주소",
                new BigDecimal(lat), new BigDecimal(lng), "ATTRACTION", MEMBER_ID, LocalDateTime.now());
        ReflectionTestUtils.setField(candidate, "candidateId", candidateId);
        return candidate;
    }

    private static RouteSegmentResponse segment(Long from, Long to) {
        return new RouteSegmentResponse(from, to, RouteSegment.Provider.KAKAO, "a", "b", RouteSegment.TravelMode.TRANSIT_WALK,
                RouteSegmentResponse.Status.CHECKING, null, null, List.of(), null, null, null, null, null, null, false);
    }
}
