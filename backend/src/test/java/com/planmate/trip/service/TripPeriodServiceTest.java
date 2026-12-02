package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.trip.dto.TripPeriodChangeRequest;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.schedule.repository.VisitRepository;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.inOrder;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;

/**
 * TRP-03-03 기간 변경 확정 확인. 일차를 새 기간으로 다시 만들고, 기간 규칙은 여행 만들기와 같다.
 */
@ExtendWith(MockitoExtension.class)
class TripPeriodServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long TRIP_ID = 12L;
    private static final Long SEOUL_ID = 1L;

    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripDayRepository tripDayRepository;
    @Mock
    private CityService cityService;
    @Mock
    private TripService tripService;
    @Mock
    private TripAccessChecker tripAccessChecker;

    @Mock
    private SyncService syncService;

    @Mock
    private VisitRepository visitRepository;

    @InjectMocks
    private TripPeriodService tripPeriodService;

    private final City seoul = City.of(1835848L, "서울", "Seoul", "KR", "대한민국", "Asia/Seoul",
            new BigDecimal("37.5665000"), new BigDecimal("126.9780000"), 10349312L);
    private final LocalDate today = DateTimeUtil.todayIn("Asia/Seoul");

    @Test
    void 날짜만_옮겨도_일차를_새_기간으로_다시_만든다() {
        Trip trip = givenTrip(today.plusDays(10), today.plusDays(12));
        LocalDate newStart = today.plusDays(20);

        tripPeriodService.changePeriod(TRIP_ID, MEMBER_ID, new TripPeriodChangeRequest(newStart, newStart.plusDays(2)));

        assertThat(trip.getStartDate()).isEqualTo(newStart);
        assertThat(trip.getEndDate()).isEqualTo(newStart.plusDays(2));
        then(tripDayRepository).should().deleteByTripId(TRIP_ID);
        List<TripDay> days = savedDays();
        assertThat(days).extracting(TripDay::getDayNo).containsExactly(1, 2, 3);
        assertThat(days.get(0).getDayDate()).isEqualTo(newStart);
        // 날짜만 옮겨도 모든 방문 항목을 일정에서 뺀다 (메모는 DB가 같이 지움, 후보는 남음)
        then(visitRepository).should().deleteByTripId(TRIP_ID);
        // 다른 참여자 화면의 기간·일차 탭을 바꾸게 알린다 (COL-06-01)
        then(syncService).should().publishTripChange(TRIP_ID, ChangeType.TRIP_PERIOD, List.of(TRIP_ID), MEMBER_ID);
    }

    @Test
    void 기간을_DB에_먼저_반영한_뒤_방문을_지운다() {
        // 방문 삭제는 JPA가 들고 있던 엔티티를 비워서(clearAutomatically), 그 뒤에 바꾼 기간은 저장되지 않는다
        givenTrip(today.plusDays(10), today.plusDays(12));
        LocalDate newStart = today.plusDays(20);

        tripPeriodService.changePeriod(TRIP_ID, MEMBER_ID, new TripPeriodChangeRequest(newStart, newStart.plusDays(2)));

        InOrder order = inOrder(tripRepository, visitRepository);
        order.verify(tripRepository).flush();
        order.verify(visitRepository).deleteByTripId(TRIP_ID);
    }

    @Test
    void 기간이_같으면_아무것도_바꾸지_않는다() {
        givenTrip(today.plusDays(10), today.plusDays(12));

        tripPeriodService.changePeriod(TRIP_ID, MEMBER_ID, new TripPeriodChangeRequest(today.plusDays(10), today.plusDays(12)));

        then(tripDayRepository).should(never()).deleteByTripId(anyLong());
        then(tripDayRepository).should(never()).saveAllAndFlush(anyList());
        then(visitRepository).should(never()).deleteByTripId(anyLong());
        then(syncService).shouldHaveNoInteractions(); // 바뀐 게 없으니 알리지 않는다
    }

    @Test
    void 이미_시작한_여행도_시작일을_그대로_두면_종료일을_바꿀_수_있다() {
        // 어제 시작한 여행: 시작일은 범위 밖이지만 바꾸지 않았으니 검사하지 않음
        Trip trip = givenTrip(today.minusDays(1), today.plusDays(1));

        tripPeriodService.changePeriod(TRIP_ID, MEMBER_ID, new TripPeriodChangeRequest(today.minusDays(1), today.plusDays(3)));

        assertThat(trip.getEndDate()).isEqualTo(today.plusDays(3));
        assertThat(savedDays()).hasSize(5);
    }

    @Test
    void 시작일을_어제로_바꾸면_시작일_범위_오류() {
        givenTrip(today.plusDays(10), today.plusDays(12));

        assertError(new TripPeriodChangeRequest(today.minusDays(1), today.plusDays(1)), ErrorCode.TRIP_START_DATE_OUT_OF_RANGE);
    }

    @Test
    void 팔일이면_여행_기간_초과_오류() {
        givenTrip(today.plusDays(10), today.plusDays(12));

        assertError(new TripPeriodChangeRequest(today.plusDays(10), today.plusDays(17)), ErrorCode.TRIP_PERIOD_TOO_LONG);
    }

    @Test
    void 종료일이_시작일보다_앞이면_날짜_순서_오류() {
        givenTrip(today.plusDays(10), today.plusDays(12));

        assertError(new TripPeriodChangeRequest(today.plusDays(10), today.plusDays(9)), ErrorCode.TRIP_END_DATE_BEFORE_START);
    }

    @Test
    void 조회_참여자는_기간을_바꿀_수_없다() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED))
                .given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID);

        assertError(new TripPeriodChangeRequest(today.plusDays(20), today.plusDays(21)), ErrorCode.EDIT_PERMISSION_DENIED);
        then(tripRepository).should(never()).findById(anyLong());
    }

    // 서울 여행 (일차 다시 만들기를 확인하려고 ID를 넣어 둠)
    private Trip givenTrip(LocalDate start, LocalDate end) {
        Trip trip = Trip.create("서울 여행", SEOUL_ID, start, end, 4, MEMBER_ID);
        ReflectionTestUtils.setField(trip, "tripId", TRIP_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        lenient().when(cityService.getCity(SEOUL_ID)).thenReturn(seoul);
        return trip;
    }

    @SuppressWarnings("unchecked")
    private List<TripDay> savedDays() {
        ArgumentCaptor<List<TripDay>> captor = ArgumentCaptor.forClass(List.class);
        then(tripDayRepository).should().saveAllAndFlush(captor.capture());
        return captor.getValue();
    }

    private void assertError(TripPeriodChangeRequest request, ErrorCode expected) {
        assertThatThrownBy(() -> tripPeriodService.changePeriod(TRIP_ID, MEMBER_ID, request))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
