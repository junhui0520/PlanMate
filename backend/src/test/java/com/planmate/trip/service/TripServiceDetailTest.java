package com.planmate.trip.service;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

/**
 * TRP-02-02 여행 상세 진입 확인. 권한 검사(A의 TripAccessChecker)·레포지토리는 가짜(Mock)로 둔다.
 */
@ExtendWith(MockitoExtension.class)
class TripServiceDetailTest {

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

    @InjectMocks
    private TripService tripService;

    private final City tokyo = City.register("place-tokyo", "도쿄", "Tokyo", "JP", "Asia/Tokyo",
            new BigDecimal("35.6764000"), new BigDecimal("139.6500000"));
    private final LocalDate start = LocalDate.of(2026, 12, 20);

    @Test
    void 참여자면_여행_정보와_내_역할과_일차를_돌려준다() {
        given(tripAccessChecker.requireParticipant(TRIP_ID, MEMBER_ID)).willReturn(Role.VIEWER);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip()));
        given(cityService.getCity(TOKYO_ID)).willReturn(tokyo);
        given(tripDayRepository.findByTripIdOrderByDayNoAsc(TRIP_ID)).willReturn(List.of(
                TripDay.of(TRIP_ID, 1, start), TripDay.of(TRIP_ID, 2, start.plusDays(1)), TripDay.of(TRIP_ID, 3, start.plusDays(2))));

        TripDetailResponse detail = tripService.getDetail(TRIP_ID, MEMBER_ID);

        assertThat(detail.tripId()).isEqualTo(TRIP_ID);
        assertThat(detail.title()).isEqualTo("도쿄 가족여행");
        assertThat(detail.city().nameKo()).isEqualTo("도쿄");
        assertThat(detail.city().timezone()).isEqualTo("Asia/Tokyo");
        assertThat(detail.city().mapProvider()).isEqualTo(City.MapProvider.GOOGLE);
        assertThat(detail.startDate()).isEqualTo(start);
        assertThat(detail.endDate()).isEqualTo(start.plusDays(2));
        assertThat(detail.peopleCount()).isEqualTo(4);
        assertThat(detail.travelMode()).isEqualTo(Trip.TravelMode.TRANSIT_WALK);
        assertThat(detail.myRole()).isEqualTo(Role.VIEWER);
        assertThat(detail.days()).extracting(TripDetailResponse.Day::dayNo).containsExactly(1, 2, 3);
        assertThat(detail.days().get(2).dayDate()).isEqualTo(start.plusDays(2));
    }

    @Test
    void 참여가_끝났거나_휴지통_여행이면_여행을_읽지_않고_접근_불가() {
        // A의 권한 검사가 막으면 그대로 올라간다 (목록을 받은 뒤 내보내진 경우 등)
        given(tripAccessChecker.requireParticipant(TRIP_ID, MEMBER_ID))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        assertThatThrownBy(() -> tripService.getDetail(TRIP_ID, MEMBER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        then(tripRepository).should(never()).findById(TRIP_ID);
    }

    // 도쿄 3일 여행 (12/20~12/22, 4명)
    private Trip trip() {
        Trip trip = Trip.create("도쿄 가족여행", TOKYO_ID, start, start.plusDays(2), 4, MEMBER_ID);
        ReflectionTestUtils.setField(trip, "tripId", TRIP_ID);
        return trip;
    }
}