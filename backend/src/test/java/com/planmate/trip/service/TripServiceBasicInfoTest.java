package com.planmate.trip.service;

import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.dto.TripCreateRequest;
import com.planmate.trip.dto.TripCreateResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import com.planmate.participant.service.ParticipantService;
import com.planmate.collab.service.SyncService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

/**
 * D 파트가 쓰는 여행 기본 정보·이동수단을 정한 여행 생성 확인 (11/29 D와 정함).
 * DB 없이 레포지토리·다른 서비스는 가짜(Mock)로 둔다.
 */
@ExtendWith(MockitoExtension.class)
class TripServiceBasicInfoTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long TRIP_ID = 12L;
    private static final Long TOKYO_ID = 3L;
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

    private final City tokyo = City.of(1850147L, "도쿄", "Tokyo", "JP", "일본", "Asia/Tokyo",
            new BigDecimal("35.6764000"), new BigDecimal("139.6500000"), 8336599L);

    @Test
    void 기본_정보에_도시_ID_도시명_지도_제공자_이동수단을_담는다() {
        Trip trip = Trip.create("도쿄 여행", TOKYO_ID, LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 12),
                4, Trip.TravelMode.CAR, MEMBER_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        given(cityService.getCity(TOKYO_ID)).willReturn(tokyo);

        TripBasicInfo info = tripService.findBasicInfo(TRIP_ID).orElseThrow();

        // 예전 4칸은 그대로
        assertThat(info.peopleCount()).isEqualTo(4);
        assertThat(info.countryCode()).isEqualTo("JP");
        // 새 4칸
        assertThat(info.cityId()).isEqualTo(TOKYO_ID);
        assertThat(info.cityName()).isEqualTo("도쿄");
        assertThat(info.mapProvider()).isEqualTo("GOOGLE");
        assertThat(info.travelMode()).isEqualTo("CAR");
    }

    @Test
    void 예전_4칸으로_만들면_새_칸은_비어_있다() {
        TripBasicInfo info = new TripBasicInfo(4, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 23), "JP");

        assertThat(info.countryCode()).isEqualTo("JP");
        assertThat(info.cityId()).isNull();
        assertThat(info.travelMode()).isNull();
    }

    @Test
    void 이동수단을_정해서_만들면_그_이동수단으로_저장한다() {
        given(duplicateRequestChecker.findProcessed(REQUEST_KEY, MEMBER_ID)).willReturn(Optional.empty());
        given(cityService.getCity(TOKYO_ID)).willReturn(tokyo);
        given(tripRepository.saveAndFlush(any(Trip.class))).willAnswer(invocation -> {
            Trip saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "tripId", TRIP_ID);
            return saved;
        });
        LocalDate start = DateTimeUtil.todayIn("Asia/Tokyo").plusDays(10);
        TripCreateRequest request = new TripCreateRequest(REQUEST_KEY, "도쿄 여행", TOKYO_ID, start, start.plusDays(2), 4);

        TripCreateResponse response = tripService.create(request, MEMBER_ID, Trip.TravelMode.CAR);

        assertThat(response.tripId()).isEqualTo(TRIP_ID);
        assertThat(savedTrip().getTravelMode()).isEqualTo(Trip.TravelMode.CAR);
    }

    @Test
    void 화면에서_만드는_여행은_대중교통_도보로_시작한다() {
        given(duplicateRequestChecker.findProcessed(REQUEST_KEY, MEMBER_ID)).willReturn(Optional.empty());
        given(cityService.getCity(TOKYO_ID)).willReturn(tokyo);
        given(tripRepository.saveAndFlush(any(Trip.class))).willAnswer(invocation -> invocation.getArgument(0));
        LocalDate start = DateTimeUtil.todayIn("Asia/Tokyo").plusDays(10);

        tripService.create(new TripCreateRequest(REQUEST_KEY, "도쿄 여행", TOKYO_ID, start, start, 1), MEMBER_ID);

        assertThat(savedTrip().getTravelMode()).isEqualTo(Trip.TravelMode.TRANSIT_WALK);
    }

    // 서비스가 저장하려고 넘긴 여행 꺼내 보기
    private Trip savedTrip() {
        ArgumentCaptor<Trip> captor = ArgumentCaptor.forClass(Trip.class);
        then(tripRepository).should().saveAndFlush(captor.capture());
        return captor.getValue();
    }
}