package com.planmate.trip.service;

import com.planmate.checklist.dto.ChecklistResponse;
import com.planmate.checklist.service.ChecklistService;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.MainResponse.UpcomingTrip;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import com.planmate.participant.service.ParticipantService;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;

/**
 * TRP-02-03 메인 화면 다가오는 여행 고르기 확인.
 */
@ExtendWith(MockitoExtension.class)
class MainServiceTest {

    private static final Long SEOUL_ID = 1L;

    @Mock
    private TripRepository tripRepository;
    @Mock
    private CityService cityService;

    @Mock
    private ParticipantService participantService;

    @Mock
    private VisitRepository visitRepository;
    @Mock
    private TripCandidateRepository tripCandidateRepository;
    @Mock
    private ChecklistService checklistService;

    @InjectMocks
    private MainService mainService;

    @BeforeEach
    void 체크리스트_기본값() {
        // 공동 체크리스트가 비어 있는 여행 (D countSharedProgress)
        lenient().when(checklistService.countSharedProgress(any())).thenReturn(new ChecklistResponse.Progress(0, 0));
    }

    private final City seoul = City.of(1835848L, "서울", "Seoul", "KR", "대한민국", "Asia/Seoul",
            new BigDecimal("37.5665000"), new BigDecimal("126.9780000"), 10349312L);
    private final LocalDate today = DateTimeUtil.todayIn("Asia/Seoul");

    @Test
    void 시작일이_가장_가까운_여행을_고르고_남은_날을_센다() {
        Trip later = trip(1L, today.plusDays(20), today.plusDays(22));
        Trip sooner = trip(2L, today.plusDays(8), today.plusDays(10));
        givenTrips(later, sooner);

        UpcomingTrip upcoming = mainService.findUpcoming(Map.of(1L, Role.OWNER, 2L, Role.EDITOR));

        assertThat(upcoming.tripId()).isEqualTo(2L);
        assertThat(upcoming.daysLeft()).isEqualTo(8); // "D-8"
        assertThat(upcoming.traveling()).isFalse();
        assertThat(upcoming.myRole()).isEqualTo(Role.EDITOR);
        assertThat(upcoming.cityName()).isEqualTo("서울");
        assertThat(upcoming.cityNameEn()).isEqualTo("Seoul");
        assertThat(upcoming.countryCode()).isEqualTo("KR");
    }

    @Test
    void 메인은_A에게_받은_내_여행과_역할로_고른다() {
        Trip trip = trip(5L, today.plusDays(3), today.plusDays(4));
        given(participantService.findMyTripRoles(7L)).willReturn(Map.of(5L, Role.VIEWER));
        givenTrips(trip);

        UpcomingTrip upcoming = mainService.getMain(7L).upcomingTrip();

        assertThat(upcoming.tripId()).isEqualTo(5L);
        assertThat(upcoming.myRole()).isEqualTo(Role.VIEWER);
    }

    @Test
    void 다가오는_여행_카드에_일정_수와_후보_수와_체크리스트_완료_수를_담는다() {
        Trip trip = trip(5L, today.plusDays(3), today.plusDays(4));
        givenTrips(trip);
        given(visitRepository.countByTripId(5L)).willReturn(4L);
        given(tripCandidateRepository.countByTripId(5L)).willReturn(12L);
        given(checklistService.countSharedProgress(5L)).willReturn(new ChecklistResponse.Progress(2, 6));

        UpcomingTrip upcoming = mainService.findUpcoming(Map.of(5L, Role.OWNER));

        // "일정 4곳 · 후보 12곳"
        assertThat(upcoming.visitCount()).isEqualTo(4);
        assertThat(upcoming.candidateCount()).isEqualTo(12);
        // "체크리스트 2/6 완료"
        assertThat(upcoming.checklistDone()).isEqualTo(2);
        assertThat(upcoming.checklistTotal()).isEqualTo(6);
    }

    @Test
    void 진행_중인_여행이면_여행_중이고_남은_날은_없다() {
        Trip ongoing = trip(1L, today.minusDays(1), today.plusDays(1));
        Trip upcomingLater = trip(2L, today.plusDays(5), today.plusDays(6));
        givenTrips(ongoing, upcomingLater);

        UpcomingTrip upcoming = mainService.findUpcoming(Map.of(1L, Role.OWNER, 2L, Role.OWNER));

        assertThat(upcoming.tripId()).isEqualTo(1L);
        assertThat(upcoming.traveling()).isTrue();
        assertThat(upcoming.daysLeft()).isNull();
    }

    @Test
    void 끝난_여행만_있으면_다가오는_여행이_없다() {
        givenTrips(trip(1L, today.minusDays(5), today.minusDays(3)));

        assertThat(mainService.findUpcoming(Map.of(1L, Role.OWNER))).isNull();
    }

    @Test
    void 오늘_끝나는_여행은_다가오는_여행이다() {
        givenTrips(trip(1L, today.minusDays(2), today));

        assertThat(mainService.findUpcoming(Map.of(1L, Role.OWNER)).tripId()).isEqualTo(1L);
    }

    @Test
    void 참여_중인_여행이_없으면_DB를_조회하지_않는다() {
        assertThat(mainService.findUpcoming(Map.of())).isNull();
        then(tripRepository).should(never()).findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(any(), any());
    }

    private void givenTrips(Trip... trips) {
        given(tripRepository.findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(any(), any())).willReturn(List.of(trips));
        lenient().when(cityService.getCity(SEOUL_ID)).thenReturn(seoul);
    }

    private Trip trip(Long tripId, LocalDate start, LocalDate end) {
        Trip trip = Trip.create("서울 여행 " + tripId, SEOUL_ID, start, end, 4, 1L);
        ReflectionTestUtils.setField(trip, "tripId", tripId);
        return trip;
    }
}
