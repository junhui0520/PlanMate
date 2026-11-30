package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

/**
 * TRP-05-01 여행 삭제(휴지통 이동) 확인.
 */
@ExtendWith(MockitoExtension.class)
class TrashServiceTest {

    private static final Long OWNER_ID = 1L;
    private static final Long TRIP_ID = 12L;

    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripAccessChecker tripAccessChecker;

    @InjectMocks
    private TrashService trashService;

    @Test
    void 소유자가_삭제하면_휴지통_상태와_삭제_시각이_남는다() {
        Trip trip = Trip.create("도쿄 여행", 3L, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 4, OWNER_ID);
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

        assertThatThrownBy(() -> trashService.moveToTrash(TRIP_ID, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.TRIP_DELETE_OWNER_ONLY);
        then(tripRepository).should(never()).findById(anyLong());
    }
}
