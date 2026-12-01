package com.planmate.route.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.route.dto.TransportModeRequest;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

/** RTE-01-01 기본 이동수단 바꾸기: 값 검사 후 B의 TripService.changeTravelMode에 맡긴다 */
@ExtendWith(MockitoExtension.class)
class TransportModeServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;

    @Mock
    private TripService tripService;

    @InjectMocks
    private TransportModeService service;

    @Test
    void 대중교통_도보와_자동차는_B_서비스로_바꾼다() {
        assertThat(service.change(TRIP_ID, MEMBER_ID, new TransportModeRequest("CAR"))).isEqualTo(Trip.TravelMode.CAR);
        then(tripService).should().changeTravelMode(TRIP_ID, MEMBER_ID, Trip.TravelMode.CAR);

        assertThat(service.change(TRIP_ID, MEMBER_ID, new TransportModeRequest(" TRANSIT_WALK ")))
                .isEqualTo(Trip.TravelMode.TRANSIT_WALK);
        then(tripService).should().changeTravelMode(TRIP_ID, MEMBER_ID, Trip.TravelMode.TRANSIT_WALK);
    }

    @Test
    void 목록에_없는_값은_바꾸지_않는다() {
        // WALK는 구간 조회 안에서만 쓰는 값(직선 700m 이하)이라 여행 이동수단으로 고를 수 없다
        for (String value : new String[] {"WALK", "BUS", "", null}) {
            assertThatThrownBy(() -> service.change(TRIP_ID, MEMBER_ID, new TransportModeRequest(value)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
        assertThatThrownBy(() -> service.change(TRIP_ID, MEMBER_ID, null)).isInstanceOf(BusinessException.class);
        then(tripService).should(never()).changeTravelMode(any(), any(), any());
    }

    @Test
    void 권한이_없으면_B_서비스의_오류를_그대로_낸다() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED))
                .given(tripService).changeTravelMode(TRIP_ID, MEMBER_ID, Trip.TravelMode.CAR);

        assertThatThrownBy(() -> service.change(TRIP_ID, MEMBER_ID, new TransportModeRequest("CAR")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EDIT_PERMISSION_DENIED));
    }
}
