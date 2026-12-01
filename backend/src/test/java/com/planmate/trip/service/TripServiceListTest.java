package com.planmate.trip.service;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.TripListResponse;
import com.planmate.trip.dto.TripSearchRequest;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import com.planmate.participant.service.ParticipantService;
import com.planmate.collab.service.SyncService;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.service.PublicPostService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;

/**
 * TRP-02-01 내 여행 목록·검색 규칙 확인. DB 없이 레포지토리·도시 서비스는 가짜(Mock)로 둔다.
 * 내 역할 목록(A의 ParticipantService.findMyTripRoles 결과)을 listTrips에 직접 넘겨서 확인한다. getMyTrips 연결은 아래 테스트.
 */
@ExtendWith(MockitoExtension.class)
class TripServiceListTest {

    private static final Long SEOUL_ID = 1L;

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

    @Mock
    private ObjectProvider<PublicPostService> publicPostServiceProvider;
    @Mock
    private PublicPostService publicPostService;

    @InjectMocks
    private TripService tripService;

    // 서울 도시 (테스트의 '오늘'도 서울 기준)
    private final City seoul = City.of(1835848L, "서울", "Seoul", "KR", "대한민국", "Asia/Seoul",
            new BigDecimal("37.5665000"), new BigDecimal("126.9780000"), 10349312L);
    private final LocalDate today = DateTimeUtil.todayIn("Asia/Seoul");
    private final LocalDateTime baseTime = LocalDateTime.of(2026, 11, 1, 10, 0);

    @Test
    void 참여_중인_여행이_없으면_빈_목록이고_DB를_조회하지_않는다() {
        PageResponse<TripListResponse> result = tripService.listTrips(search(null, null, null), Map.of());

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();
        assertThat(result.hasNext()).isFalse();
        then(tripRepository).should(never()).findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(any(), any());
    }

    @Test
    void 카드에는_제목_도시_기간_인원_내_역할을_담는다() {
        Trip trip = trip(12L, "도쿄 가족여행", today.plusDays(10), today.plusDays(13), 0);
        givenMyTrips(List.of(trip));

        TripListResponse card = tripService.listTrips(search(null, null, null), Map.of(12L, Role.EDITOR))
                .content().get(0);

        assertThat(card.tripId()).isEqualTo(12L);
        assertThat(card.title()).isEqualTo("도쿄 가족여행");
        assertThat(card.cityName()).isEqualTo("서울");
        assertThat(card.startDate()).isEqualTo(today.plusDays(10));
        assertThat(card.endDate()).isEqualTo(today.plusDays(13));
        assertThat(card.peopleCount()).isEqualTo(4);
        assertThat(card.myRole()).isEqualTo(Role.EDITOR);
        assertThat(card.traveling()).isFalse();
    }

    @Test
    void 내_여행_목록은_A에게_받은_내_여행과_역할로_만든다() {
        Trip trip = trip(12L, "도쿄 가족여행", today.plusDays(10), today.plusDays(13), 0);
        given(participantService.findMyTripRoles(7L)).willReturn(Map.of(12L, Role.VIEWER));
        givenMyTrips(List.of(trip));

        TripListResponse card = tripService.getMyTrips(search(null, null, null), 7L).content().get(0);

        assertThat(card.tripId()).isEqualTo(12L);
        assertThat(card.myRole()).isEqualTo(Role.VIEWER);
        // 휴지통 여행도 받은 ID에 들어 있어서, 활성만 DB에서 거른다
        then(tripRepository).should().findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(Set.of(12L), Trip.Status.ACTIVE);
    }

    @Test
    void 소유자_카드에는_공개_상태와_공개_중인_게시물_ID를_담는다() {
        Trip trip = trip(12L, "도쿄 가족여행", today.plusDays(10), today.plusDays(13), 0);
        givenMyTrips(List.of(trip));
        given(publicPostServiceProvider.getIfAvailable()).willReturn(publicPostService);
        given(publicPostService.findShareStatus(12L))
                .willReturn(new PostShareStatusResponse(PostShareStatusResponse.Status.PUBLIC, 7L, "도쿄", null));

        TripListResponse card = tripService.listTrips(search(null, null, null), Map.of(12L, Role.OWNER)).content().get(0);

        assertThat(card.shareStatus()).isEqualTo(PostShareStatusResponse.Status.PUBLIC); // 화면 "공개"
        assertThat(card.publicPostId()).isEqualTo(7L); // "공개"를 누르면 공개 상세로
    }

    @Test
    void 비공개로_바꾼_게시물이면_게시물_ID는_주지_않는다() {
        Trip trip = trip(12L, "도쿄 가족여행", today.plusDays(10), today.plusDays(13), 0);
        givenMyTrips(List.of(trip));
        given(publicPostServiceProvider.getIfAvailable()).willReturn(publicPostService);
        given(publicPostService.findShareStatus(12L))
                .willReturn(new PostShareStatusResponse(PostShareStatusResponse.Status.PRIVATE, 7L, "도쿄", null));

        TripListResponse card = tripService.listTrips(search(null, null, null), Map.of(12L, Role.OWNER)).content().get(0);

        assertThat(card.shareStatus()).isEqualTo(PostShareStatusResponse.Status.PRIVATE); // 화면 "비공개"
        assertThat(card.publicPostId()).isNull();
    }

    @Test
    void 편집_조회_참여자_카드에는_공개_상태를_담지_않고_D를_부르지_않는다() {
        Trip trip = trip(12L, "도쿄 가족여행", today.plusDays(10), today.plusDays(13), 0);
        givenMyTrips(List.of(trip));

        TripListResponse card = tripService.listTrips(search(null, null, null), Map.of(12L, Role.EDITOR)).content().get(0);

        assertThat(card.shareStatus()).isNull();
        assertThat(card.publicPostId()).isNull();
        then(publicPostServiceProvider).shouldHaveNoInteractions();
    }

    @Test
    void 다가오는_여행_탭에는_진행_중_여행이_들어가고_끝난_여행은_빠진다() {
        Trip ongoing = trip(1L, "진행 중", today.minusDays(1), today.plusDays(1), 0);
        Trip endsToday = trip(2L, "오늘 끝남", today.minusDays(2), today, 1);
        Trip ended = trip(3L, "어제 끝남", today.minusDays(3), today.minusDays(1), 2);
        givenMyTrips(List.of(ongoing, endsToday, ended));

        PageResponse<TripListResponse> result = tripService.listTrips(search("UPCOMING", null, null), roles(1L, 2L, 3L));

        assertThat(result.content()).extracting(TripListResponse::tripId).containsExactly(1L, 2L);
        assertThat(result.content().get(0).traveling()).isTrue(); // "여행 중" 배지
    }

    @Test
    void 지난_여행_탭에는_종료일이_오늘보다_앞인_여행만_나온다() {
        Trip ongoing = trip(1L, "진행 중", today.minusDays(1), today.plusDays(1), 0);
        Trip ended = trip(3L, "어제 끝남", today.minusDays(3), today.minusDays(1), 1);
        givenMyTrips(List.of(ongoing, ended));

        PageResponse<TripListResponse> result = tripService.listTrips(search("PAST", null, null), roles(1L, 3L));

        assertThat(result.content()).extracting(TripListResponse::tripId).containsExactly(3L);
        assertThat(result.content().get(0).traveling()).isFalse();
    }

    @Test
    void 전체_탭에는_다가오는_여행과_지난_여행이_모두_나온다() {
        Trip ongoing = trip(1L, "진행 중", today.minusDays(1), today.plusDays(1), 0);
        Trip ended = trip(3L, "어제 끝남", today.minusDays(3), today.minusDays(1), 1);
        givenMyTrips(List.of(ongoing, ended));

        PageResponse<TripListResponse> result = tripService.listTrips(search(null, null, null), roles(1L, 3L));

        assertThat(result.content()).extracting(TripListResponse::tripId).containsExactly(1L, 3L);
    }

    @Test
    void 도시_영문명을_대소문자_상관없이_검색할_수_있다() {
        Trip trip = trip(1L, "가족여행", today.plusDays(1), today.plusDays(2), 0);
        givenMyTrips(List.of(trip));

        PageResponse<TripListResponse> result = tripService.listTrips(search(null, "  sEoU  ", null), roles(1L));

        assertThat(result.content()).hasSize(1);
        assertThat(result.totalElements()).isEqualTo(1);
    }

    @Test
    void 제목_일부로_검색하고_맞지_않는_여행은_빠진다() {
        Trip family = trip(1L, "부모님과 가족여행", today.plusDays(1), today.plusDays(2), 0);
        Trip friends = trip(2L, "친구 여행", today.plusDays(1), today.plusDays(2), 1);
        givenMyTrips(List.of(family, friends));

        PageResponse<TripListResponse> result = tripService.listTrips(search(null, "가족", null), roles(1L, 2L));

        assertThat(result.content()).extracting(TripListResponse::tripId).containsExactly(1L);
        assertThat(result.totalElements()).isEqualTo(1);
    }

    @Test
    void 검색_결과가_없으면_빈_목록이다() {
        Trip trip = trip(1L, "가족여행", today.plusDays(1), today.plusDays(2), 0);
        givenMyTrips(List.of(trip));

        PageResponse<TripListResponse> result = tripService.listTrips(search(null, "파리", null), roles(1L));

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();
    }

    @Test
    void 공백만_있는_검색어는_검색하지_않고_전체를_준다() {
        Trip trip = trip(1L, "가족여행", today.plusDays(1), today.plusDays(2), 0);
        givenMyTrips(List.of(trip));

        PageResponse<TripListResponse> result = tripService.listTrips(search(null, "   ", null), roles(1L));

        assertThat(result.content()).hasSize(1);
    }

    @Test
    void 열두_개면_처음엔_10개와_다음_있음_이어_받으면_나머지_2개() {
        // 1번이 가장 최근에 만든 여행 (만든 시각 최신순)
        List<Trip> trips = new ArrayList<>();
        Map<Long, Role> myRoles = new LinkedHashMap<>();
        for (long id = 1; id <= 12; id++) {
            trips.add(trip(id, "여행 " + id, today.plusDays(1), today.plusDays(2), -(int) id));
            myRoles.put(id, Role.VIEWER);
        }
        givenMyTrips(trips);

        PageResponse<TripListResponse> first = tripService.listTrips(search(null, null, null), myRoles);
        assertThat(first.content()).hasSize(10);
        assertThat(first.hasNext()).isTrue();
        assertThat(first.totalElements()).isEqualTo(12);
        assertThat(first.totalPages()).isEqualTo(2);

        // 마지막 카드(10번) 다음부터
        given(tripRepository.findById(10L)).willReturn(Optional.of(trips.get(9)));
        PageResponse<TripListResponse> second = tripService.listTrips(new TripSearchRequest(null, null, 10L, 1), myRoles);
        assertThat(second.content()).extracting(TripListResponse::tripId).containsExactly(11L, 12L);
        assertThat(second.hasNext()).isFalse();
        assertThat(second.page()).isEqualTo(1);
    }

    @Test
    void 만든_시각이_같으면_여행_ID가_작은_쪽이_다음에_온다() {
        Trip newer = trip(8L, "여행 8", today.plusDays(1), today.plusDays(2), 0);
        Trip older = trip(5L, "여행 5", today.plusDays(1), today.plusDays(2), 0); // 같은 시각
        givenMyTrips(List.of(newer, older));
        given(tripRepository.findById(8L)).willReturn(Optional.of(newer));

        PageResponse<TripListResponse> result = tripService.listTrips(new TripSearchRequest(null, null, 8L, 1), roles(8L, 5L));

        assertThat(result.content()).extracting(TripListResponse::tripId).containsExactly(5L);
    }

    @Test
    void 이어_받기_기준_여행이_없으면_입력값_오류() {
        given(tripRepository.findById(anyLong())).willReturn(Optional.empty());

        assertError(new TripSearchRequest(null, null, 999L, 1), ErrorCode.INVALID_INPUT);
    }

    @Test
    void 모르는_탭이면_입력값_오류() {
        assertError(search("TRASH", null, null), ErrorCode.INVALID_INPUT);
    }

    @Test
    void 검색어가_51자면_입력값_오류() {
        assertError(search(null, "가".repeat(51), null), ErrorCode.INVALID_INPUT);
    }

    @Test
    void 검색어가_이모지_50개면_검색한다() {
        givenMyTrips(List.of(trip(1L, "가족여행", today.plusDays(1), today.plusDays(2), 0)));

        PageResponse<TripListResponse> result = tripService.listTrips(search(null, "😀".repeat(50), null), roles(1L));

        assertThat(result.content()).isEmpty();
    }

    @Test
    void 요청_번호가_음수면_입력값_오류() {
        assertError(new TripSearchRequest(null, null, null, -1), ErrorCode.INVALID_INPUT);
    }

    // 내 여행 목록 조회 결과 (DB가 이미 만든 시각 최신순으로 줬다고 가정)
    private void givenMyTrips(List<Trip> trips) {
        given(tripRepository.findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(any(), any())).willReturn(trips);
        lenient().when(cityService.getCity(SEOUL_ID)).thenReturn(seoul);
    }

    // 서울 여행 (인원 4명). minutesFromBase로 만든 시각을 정한다(클수록 최근)
    private Trip trip(Long tripId, String title, LocalDate start, LocalDate end, int minutesFromBase) {
        Trip trip = Trip.create(title, SEOUL_ID, start, end, 4, 1L);
        ReflectionTestUtils.setField(trip, "tripId", tripId);
        ReflectionTestUtils.setField(trip, "createdAt", baseTime.plusMinutes(minutesFromBase));
        return trip;
    }

    private Map<Long, Role> roles(Long... tripIds) {
        Map<Long, Role> roles = new LinkedHashMap<>();
        for (Long id : tripIds) {
            roles.put(id, Role.OWNER);
        }
        return roles;
    }

    private TripSearchRequest search(String tab, String q, Integer page) {
        return new TripSearchRequest(tab, q, null, page);
    }

    private void assertError(TripSearchRequest request, ErrorCode expected) {
        assertThatThrownBy(() -> tripService.listTrips(request, Map.of(1L, Role.OWNER)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}