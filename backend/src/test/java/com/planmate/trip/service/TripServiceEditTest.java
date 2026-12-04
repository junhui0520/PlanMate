package com.planmate.trip.service;

import com.planmate.budget.service.BudgetService;
import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.dto.TripUpdateRequest;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import com.planmate.participant.service.ParticipantService;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.springframework.beans.factory.ObjectProvider;
import com.planmate.schedule.service.ScheduleService;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * TRP-03-01 여행 정보 수정(제목·인원), RTE-01-01 이동수단 변경 확인.
 */
@ExtendWith(MockitoExtension.class)
class TripServiceEditTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long TRIP_ID = 12L;
    private static final Long TOKYO_ID = 3L;

    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripDayRepository tripDayRepository;
    @Mock
    private CityService cityService;
    @Mock
    private DuplicateRequestChecker duplicateRequestChecker;
    @Mock
    private TripAccessChecker tripAccessChecker;

    @Mock
    private ParticipantService participantService;

    @Mock
    private SyncService syncService;

    // 이동수단 변경 뒤 구간 다시 조회 (RTE-01-01). 생성자의 ObjectProvider 칸에 이 가짜가 들어간다
    @Mock
    private ObjectProvider<ScheduleService> scheduleServiceProvider;

    @Mock
    private ScheduleService scheduleService;

    @InjectMocks
    private TripService tripService;

    private final City tokyo = City.of(1850147L, "도쿄", "Tokyo", "JP", "일본", "Asia/Tokyo",
            new BigDecimal("35.6764000"), new BigDecimal("139.6500000"), 8336599L);

    @Test
    void 제목과_인원을_바꾸고_바뀐_여행_정보를_돌려준다() {
        Trip trip = givenTrip();

        TripDetailResponse detail = tripService.updateInfo(TRIP_ID, MEMBER_ID, new TripUpdateRequest("  도쿄 가족여행\n2탄 ", 5));

        // 줄바꿈은 공백 1칸, 앞뒤 공백은 지움 (TRP-01-01 규칙과 같음)
        assertThat(trip.getTitle()).isEqualTo("도쿄 가족여행 2탄");
        assertThat(trip.getPeopleCount()).isEqualTo(5);
        assertThat(trip.getUpdatedBy()).isEqualTo(MEMBER_ID);
        assertThat(detail.title()).isEqualTo("도쿄 가족여행 2탄");
        assertThat(detail.peopleCount()).isEqualTo(5);
        // 다른 참여자 화면의 제목·인원을 바꾸게 알린다 (COL-06-01)
        then(syncService).should().publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), MEMBER_ID);
    }

    @Test
    void 인원이_바뀌면_D에_경비_다시_계산을_맡긴다() {
        givenTrip(); // 4명
        BudgetService budgetService = mock(BudgetService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<BudgetService> budgetProvider = mock(ObjectProvider.class);
        given(budgetProvider.getIfAvailable()).willReturn(budgetService);
        ReflectionTestUtils.setField(tripService, "budgetServiceProvider", budgetProvider);

        tripService.updateInfo(TRIP_ID, MEMBER_ID, new TripUpdateRequest("도쿄 여행", 6));

        then(budgetService).should().onPeopleCountChanged(TRIP_ID, 6, MEMBER_ID);
    }

    @Test
    void 제목만_바꾸면_경비는_다시_계산하지_않는다() {
        givenTrip(); // 4명
        BudgetService budgetService = mock(BudgetService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<BudgetService> budgetProvider = mock(ObjectProvider.class);
        lenient().when(budgetProvider.getIfAvailable()).thenReturn(budgetService);
        ReflectionTestUtils.setField(tripService, "budgetServiceProvider", budgetProvider);

        tripService.updateInfo(TRIP_ID, MEMBER_ID, new TripUpdateRequest("도쿄 가족여행", 4));

        then(budgetService).shouldHaveNoInteractions();
    }

    @Test
    void 조회_참여자가_고치려고_하면_편집_권한_없음() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED))
                .given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID);

        assertThatThrownBy(() -> tripService.updateInfo(TRIP_ID, MEMBER_ID, new TripUpdateRequest("새 제목", 4)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.EDIT_PERMISSION_DENIED);
        then(syncService).shouldHaveNoInteractions(); // 저장하지 않았으니 알리지도 않는다
    }

    @Test
    void 이동수단을_자동차로_바꾼다() {
        Trip trip = Trip.create("도쿄 여행", TOKYO_ID, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 4, MEMBER_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));

        given(scheduleServiceProvider.getObject()).willReturn(scheduleService);

        tripService.changeTravelMode(TRIP_ID, MEMBER_ID, Trip.TravelMode.CAR);

        assertThat(trip.getTravelMode()).isEqualTo(Trip.TravelMode.CAR);
        assertThat(trip.getUpdatedBy()).isEqualTo(MEMBER_ID);
        then(syncService).should().publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), MEMBER_ID);
        // 이동수단이 구간 캐시 기준이라 여행 전체 구간을 다시 넘긴다 (11/30 C와 정함)
        then(scheduleService).should().requestAllSegments(TRIP_ID);
    }

    // 도쿄 3일 여행 4명 + 상세 응답에 필요한 가짜 값
    private Trip givenTrip() {
        Trip trip = Trip.create("도쿄 여행", TOKYO_ID, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 4, MEMBER_ID);
        ReflectionTestUtils.setField(trip, "tripId", TRIP_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        lenient().when(tripAccessChecker.requireParticipant(TRIP_ID, MEMBER_ID)).thenReturn(Role.EDITOR);
        lenient().when(cityService.getCity(TOKYO_ID)).thenReturn(tokyo);
        lenient().when(tripDayRepository.findByTripIdOrderByDayNoAsc(TRIP_ID)).thenReturn(List.of());
        return trip;
    }
}
