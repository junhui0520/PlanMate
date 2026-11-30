package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.trip.dto.TrashListResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.service.ParticipantService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;

/**
 * TRP-05-01 휴지통 이동, 05-02 휴지통 목록, 05-03 복원 확인.
 */
@ExtendWith(MockitoExtension.class)
class TrashServiceTest {

    private static final Long OWNER_ID = 1L;
    private static final Long TRIP_ID = 12L;
    private static final Long SEOUL_ID = 1L;

    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private CityService cityService;
    @Mock
    private TripService tripService;

    @Mock
    private ParticipantService participantService;

    @InjectMocks
    private TrashService trashService;

    private final City seoul = City.register("place-seoul", "서울", "Seoul", "KR", "Asia/Seoul",
            new BigDecimal("37.5665000"), new BigDecimal("126.9780000"));

    // ===== TRP-05-01 휴지통 이동 =====

    @Test
    void 소유자가_삭제하면_휴지통_상태와_삭제_시각이_남는다() {
        Trip trip = trip(TRIP_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        LocalDateTime before = LocalDateTime.now();

        trashService.moveToTrash(TRIP_ID, OWNER_ID);

        assertThat(trip.getStatus()).isEqualTo(Trip.Status.TRASHED);
        assertThat(trip.getDeletedAt()).isAfterOrEqualTo(before); // 영구 삭제 시각 = 이 시각 + 7일
        assertThat(trip.getUpdatedBy()).isEqualTo(OWNER_ID);
    }

    @Test
    void 소유자가_아니면_소유자만_삭제할_수_있다는_오류() {
        willThrow(new BusinessException(ErrorCode.TRIP_DELETE_OWNER_ONLY))
                .given(tripAccessChecker).requireOwner(TRIP_ID, 2L, ErrorCode.TRIP_DELETE_OWNER_ONLY);

        assertError(() -> trashService.moveToTrash(TRIP_ID, 2L), ErrorCode.TRIP_DELETE_OWNER_ONLY);
        then(tripRepository).should(never()).findById(anyLong());
    }

    // ===== TRP-05-02 휴지통 목록 =====

    @Test
    void 휴지통_목록에는_영구_삭제_예정_시각이_삭제_시각_7일_뒤로_나온다() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 12, 0);
        Trip recent = trashed(12L, now.minusDays(1));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(any(), any())).willReturn(List.of(recent));
        given(cityService.getCity(SEOUL_ID)).willReturn(seoul);

        List<TrashListResponse> list = trashService.listTrash(Set.of(12L), now);

        assertThat(list).hasSize(1);
        assertThat(list.get(0).cityName()).isEqualTo("서울");
        assertThat(list.get(0).deletedAt()).isEqualTo(now.minusDays(1));
        assertThat(list.get(0).purgeAt()).isEqualTo(now.minusDays(1).plusDays(7));
    }

    @Test
    void 보관_기간이_지난_여행은_영구_삭제_전이라도_목록에_나오지_않는다() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 12, 0);
        Trip expired = trashed(11L, now.minusDays(7)); // 딱 7일 지남 = 예정 시각이 지금
        Trip alive = trashed(12L, now.minusDays(6));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(any(), any())).willReturn(List.of(alive, expired));
        given(cityService.getCity(SEOUL_ID)).willReturn(seoul);

        List<TrashListResponse> list = trashService.listTrash(Set.of(11L, 12L), now);

        assertThat(list).extracting(TrashListResponse::tripId).containsExactly(12L);
    }

    @Test
    void 휴지통_목록은_내_여행_중_소유한_여행만_본다() {
        // 편집·조회로 참여한 여행은 휴지통 목록에 넣지 않는다
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(
                11L, Role.OWNER, 12L, Role.EDITOR, 13L, Role.VIEWER, 14L, Role.OWNER));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(any(), any())).willReturn(List.of());

        trashService.getTrash(OWNER_ID);

        then(tripRepository).should().findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 14L), Trip.Status.TRASHED);
    }

    @Test
    void 소유한_여행이_없으면_빈_목록이고_DB를_조회하지_않는다() {
        assertThat(trashService.listTrash(Set.of(), LocalDateTime.now())).isEmpty();
        then(tripRepository).should(never()).findByTripIdInAndStatusOrderByDeletedAtDesc(any(), any());
    }

    // ===== TRP-05-03 복원 =====

    @Test
    void 복원하면_활성_상태로_돌아오고_삭제_시각이_비워진다() {
        Trip trip = trashed(TRIP_ID, LocalDateTime.now().minusDays(2));
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        given(tripService.countActiveTrips(OWNER_ID)).willReturn(2);

        trashService.restore(TRIP_ID, OWNER_ID);

        assertThat(trip.getStatus()).isEqualTo(Trip.Status.ACTIVE);
        assertThat(trip.getDeletedAt()).isNull();
    }

    @Test
    void 복원할_때는_회원_행을_잠근_뒤_개수를_세고_소유자를_뺀_참여_관계를_지운다() {
        Trip trip = trashed(TRIP_ID, LocalDateTime.now().minusDays(2));
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        given(tripService.countActiveTrips(OWNER_ID)).willReturn(2);

        trashService.restore(TRIP_ID, OWNER_ID);

        InOrder order = inOrder(participantService, tripService);
        order.verify(participantService).lockForTripCount(OWNER_ID);
        order.verify(tripService).countActiveTrips(OWNER_ID);
        order.verify(participantService).deleteParticipantsExceptOwner(TRIP_ID);
    }

    @Test
    void 개수_초과로_복원하지_못하면_참여_관계를_지우지_않는다() {
        Trip trip = trashed(TRIP_ID, LocalDateTime.now().minusDays(1));
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        given(tripService.countActiveTrips(OWNER_ID)).willReturn(3);

        assertError(() -> trashService.restore(TRIP_ID, OWNER_ID), ErrorCode.TRIP_RESTORE_LIMIT_EXCEEDED);
        then(participantService).should(never()).deleteParticipantsExceptOwner(anyLong());
    }

    @Test
    void 영구_삭제_예정_시각이_지났으면_복원_불가() {
        Trip trip = trashed(TRIP_ID, LocalDateTime.now().minusDays(8));
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));

        assertError(() -> trashService.restore(TRIP_ID, OWNER_ID), ErrorCode.TRIP_RESTORE_EXPIRED);
        assertThat(trip.getStatus()).isEqualTo(Trip.Status.TRASHED);
    }

    @Test
    void 활성_여행이_이미_3개면_복원_불가() {
        Trip trip = trashed(TRIP_ID, LocalDateTime.now().minusDays(1));
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        given(tripService.countActiveTrips(OWNER_ID)).willReturn(3);

        assertError(() -> trashService.restore(TRIP_ID, OWNER_ID), ErrorCode.TRIP_RESTORE_LIMIT_EXCEEDED);
        assertThat(trip.getStatus()).isEqualTo(Trip.Status.TRASHED);
    }

    @Test
    void 휴지통_여행의_소유자가_아니면_복원할_수_없다() {
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE))
                .given(tripAccessChecker).requireOwnerOfTrashed(TRIP_ID, 2L);

        assertError(() -> trashService.restore(TRIP_ID, 2L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
    }

    // ===== 도우미 =====

    private Trip trip(Long tripId) {
        Trip trip = Trip.create("서울 여행", SEOUL_ID, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 4, OWNER_ID);
        ReflectionTestUtils.setField(trip, "tripId", tripId);
        return trip;
    }

    // 휴지통에 있는 여행 (deletedAt에 삭제)
    private Trip trashed(Long tripId, LocalDateTime deletedAt) {
        Trip trip = trip(tripId);
        trip.moveToTrash(deletedAt, OWNER_ID);
        return trip;
    }

    private void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
