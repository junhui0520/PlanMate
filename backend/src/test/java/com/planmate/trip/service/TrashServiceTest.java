package com.planmate.trip.service;

import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.dto.TrashListResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.PurgeLog;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.PurgeLogRepository;
import com.planmate.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Duration;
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
import static org.mockito.Mockito.times;

/**
 * TRP-05-01 휴지통 이동, 05-02 휴지통 목록, 05-03 복원, 05-04·05 영구 삭제, ACC-06 탈퇴용 삭제·재가입 복원·영구 삭제 확인.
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
    @Mock
    private PurgeLogRepository purgeLogRepository;
    @Mock
    private PlatformTransactionManager transactionManager; // 가짜라 실제 DB 트랜잭션 없이 안쪽 코드만 실행된다

    @Mock
    private SyncService syncService;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private TrashService trashService;

    private final City seoul = City.of(1835848L, "서울", "Seoul", "KR", "대한민국", "Asia/Seoul",
            new BigDecimal("37.5665000"), new BigDecimal("126.9780000"), 10349312L);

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
        // 열어 둔 참여자 화면에 접근 종료를 보낸다 (지운 소유자 화면은 빼고)
        then(syncService).should().endTripAccess(TRIP_ID, OWNER_ID);
        // 소유자를 뺀 참여자에게 삭제 알림 (SUP-03-02, 받는 사람은 A가 정함)
        then(notificationService).should().notifyTripDeleted(TRIP_ID, OWNER_ID);
    }

    @Test
    void 소유자가_아니면_소유자만_삭제할_수_있다는_오류() {
        willThrow(new BusinessException(ErrorCode.TRIP_DELETE_OWNER_ONLY))
                .given(tripAccessChecker).requireOwner(TRIP_ID, 2L, ErrorCode.TRIP_DELETE_OWNER_ONLY);

        assertError(() -> trashService.moveToTrash(TRIP_ID, 2L), ErrorCode.TRIP_DELETE_OWNER_ONLY);
        then(tripRepository).should(never()).findById(anyLong());
        then(syncService).shouldHaveNoInteractions();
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

    // ===== TRP-05-04 보관 기간 만료 영구 삭제 =====

    @Test
    void 보관_기간이_끝난_여행을_지우되_소유자가_탈퇴_처리_중인_여행은_뺀다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 8, 4, 0);
        given(participantService.findTripIdsOwnedByWithdrawnMembers()).willReturn(Set.of(11L));
        // 지금 - 7일 이전에 지운 여행만 대상
        given(tripRepository.findByStatusAndDeletedAtLessThanEqual(Trip.Status.TRASHED, now.minusDays(7)))
                .willReturn(List.of(trashed(11L, now.minusDays(9)), trashed(12L, now.minusDays(8))));
        given(tripRepository.deleteByTripIdAndStatus(12L, Trip.Status.TRASHED)).willReturn(1);

        int purged = trashService.purgeExpired(now);

        assertThat(purged).isEqualTo(1);
        then(tripRepository).should().deleteByTripIdAndStatus(12L, Trip.Status.TRASHED);
        then(tripRepository).should(never()).deleteByTripIdAndStatus(11L, Trip.Status.TRASHED);
        PurgeLog saved = savedLog();
        assertThat(saved.getTripId()).isEqualTo(12L);
        assertThat(saved.getResult()).isEqualTo(PurgeLog.Result.SUCCESS);
        assertThat(saved.getRetryCount()).isZero();
    }

    @Test
    void 하나가_실패해도_다른_여행은_지우고_실패는_기록한다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 8, 4, 0);
        given(participantService.findTripIdsOwnedByWithdrawnMembers()).willReturn(Set.of());
        given(tripRepository.findByStatusAndDeletedAtLessThanEqual(Trip.Status.TRASHED, now.minusDays(7)))
                .willReturn(List.of(trashed(11L, now.minusDays(9)), trashed(12L, now.minusDays(8))));
        // 11번은 DB 오류, 지난 실행에서도 2번 실패했음
        given(tripRepository.deleteByTripIdAndStatus(11L, Trip.Status.TRASHED))
                .willThrow(new org.springframework.dao.DataIntegrityViolationException("x"));
        given(purgeLogRepository.countByTripIdAndResult(11L, PurgeLog.Result.FAIL)).willReturn(2L);
        given(tripRepository.deleteByTripIdAndStatus(12L, Trip.Status.TRASHED)).willReturn(1);

        int purged = trashService.purgeExpired(now);

        assertThat(purged).isEqualTo(1);
        ArgumentCaptor<PurgeLog> captor = ArgumentCaptor.forClass(PurgeLog.class);
        then(purgeLogRepository).should(times(2)).save(captor.capture());
        PurgeLog failed = captor.getAllValues().get(0);
        assertThat(failed.getTripId()).isEqualTo(11L);
        assertThat(failed.getResult()).isEqualTo(PurgeLog.Result.FAIL);
        assertThat(failed.getFailReason()).isEqualTo("DataIntegrityViolationException"); // 오류 종류만, 여행 데이터 없음
        assertThat(failed.getRetryCount()).isEqualTo(2);
        assertThat(captor.getAllValues().get(1).getResult()).isEqualTo(PurgeLog.Result.SUCCESS);
    }

    @Test
    void 영구_삭제할_때_여행을_지우기_전에_그_여행_알림을_먼저_지운다() {
        given(tripRepository.deleteByTripIdAndStatus(TRIP_ID, Trip.Status.TRASHED)).willReturn(1);

        assertThat(trashService.purgeOne(TRIP_ID)).isTrue();

        // 여행 행을 지우면 DB가 알림의 TRIP_ID를 비워서 그 뒤엔 찾을 수 없다
        InOrder order = inOrder(notificationService, tripRepository);
        order.verify(notificationService).deleteByTripId(TRIP_ID);
        order.verify(tripRepository).deleteByTripIdAndStatus(TRIP_ID, Trip.Status.TRASHED);
    }

    @Test
    void 그사이_복원돼서_지운_여행이_없으면_기록_없이_건너뛴다() {
        given(tripRepository.deleteByTripIdAndStatus(TRIP_ID, Trip.Status.TRASHED)).willReturn(0);

        assertThat(trashService.purgeOne(TRIP_ID)).isTrue();
        then(purgeLogRepository).should(never()).save(any());
    }

    // ===== TRP-05-05 휴지통 비우기·개별 영구 삭제 =====

    @Test
    void 휴지통을_비우면_소유한_휴지통_여행만_모두_지운다() {
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(11L, Role.OWNER, 12L, Role.OWNER, 13L, Role.EDITOR));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(trashed(12L, LocalDateTime.now().minusDays(1)), trashed(11L, LocalDateTime.now().minusDays(2))));
        given(tripRepository.deleteByTripIdAndStatus(any(), any())).willReturn(1);

        trashService.emptyTrash(OWNER_ID);

        then(tripRepository).should().deleteByTripIdAndStatus(12L, Trip.Status.TRASHED);
        then(tripRepository).should().deleteByTripIdAndStatus(11L, Trip.Status.TRASHED);
    }

    @Test
    void 비우다가_하나라도_실패하면_나머지는_지우고_비우기_실패_오류() {
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(11L, Role.OWNER, 12L, Role.OWNER));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(trashed(12L, LocalDateTime.now().minusDays(1)), trashed(11L, LocalDateTime.now().minusDays(2))));
        given(tripRepository.deleteByTripIdAndStatus(12L, Trip.Status.TRASHED))
                .willThrow(new org.springframework.dao.QueryTimeoutException("x"));
        given(tripRepository.deleteByTripIdAndStatus(11L, Trip.Status.TRASHED)).willReturn(1);

        assertError(() -> trashService.emptyTrash(OWNER_ID), ErrorCode.TRASH_EMPTY_FAILED);
        then(tripRepository).should().deleteByTripIdAndStatus(11L, Trip.Status.TRASHED); // 실패 뒤에도 이어서 지움
    }

    @Test
    void 소유한_여행이_없으면_비울_것이_없다() {
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(13L, Role.VIEWER));

        trashService.emptyTrash(OWNER_ID);

        then(tripRepository).should(never()).findByTripIdInAndStatusOrderByDeletedAtDesc(any(), any());
    }

    @Test
    void 휴지통_여행_하나를_영구_삭제한다() {
        given(tripRepository.deleteByTripIdAndStatus(TRIP_ID, Trip.Status.TRASHED)).willReturn(1);

        trashService.purgeTrip(TRIP_ID, OWNER_ID);

        then(tripAccessChecker).should().requireOwnerOfTrashed(TRIP_ID, OWNER_ID);
        assertThat(savedLog().getResult()).isEqualTo(PurgeLog.Result.SUCCESS);
    }

    @Test
    void 휴지통_여행의_소유자가_아니면_영구_삭제할_수_없다() {
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE))
                .given(tripAccessChecker).requireOwnerOfTrashed(TRIP_ID, 2L);

        assertError(() -> trashService.purgeTrip(TRIP_ID, 2L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        then(tripRepository).should(never()).deleteByTripIdAndStatus(any(), any());
    }

    @Test
    void 개별_영구_삭제에_실패하면_삭제_실패_오류() {
        given(tripRepository.deleteByTripIdAndStatus(TRIP_ID, Trip.Status.TRASHED))
                .willThrow(new org.springframework.dao.QueryTimeoutException("x"));

        assertError(() -> trashService.purgeTrip(TRIP_ID, OWNER_ID), ErrorCode.TRIP_PURGE_FAILED);
    }

    // ===== ACC-06 탈퇴용 삭제·재가입 복원·영구 삭제 =====

    @Test
    void 탈퇴로_지우면_휴지통_상태에_탈퇴_삭제_표시가_남고_일반_삭제_알림은_없다() {
        Trip trip = trip(TRIP_ID);
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(trip));
        LocalDateTime before = LocalDateTime.now();

        trashService.deleteForWithdrawal(TRIP_ID, OWNER_ID);

        assertThat(trip.getStatus()).isEqualTo(Trip.Status.TRASHED); // 참여자 접근·공개·초대는 휴지통과 같이 막힘
        assertThat(trip.isWithdrawalDeleted()).isTrue();
        assertThat(trip.getDeletedAt()).isAfterOrEqualTo(before);
        then(tripAccessChecker).should().requireOwner(TRIP_ID, OWNER_ID, ErrorCode.TRIP_DELETE_OWNER_ONLY);
        then(syncService).should().endTripAccess(TRIP_ID, OWNER_ID);
        then(notificationService).should(never()).notifyTripDeleted(anyLong(), anyLong());
    }

    @Test
    void 탈퇴_삭제는_부르는_쪽_트랜잭션이_있어야_한다() throws NoSuchMethodException {
        assertMandatory(TrashService.class.getMethod("deleteForWithdrawal", Long.class, Long.class));
        assertMandatory(TrashService.class.getMethod("restoreForWithdrawal", Long.class));
        assertMandatory(TrashService.class.getMethod("purgeForWithdrawal", Long.class));
        assertMandatory(TrashService.class.getMethod("resumeTrashAfterRejoin", Long.class, LocalDateTime.class));
    }

    @Test
    void 탈퇴로_지운_여행은_휴지통_목록에_나오지_않는다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 8, 12, 0);
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(withdrawalDeleted(11L, now.minusDays(1)), trashed(12L, now.minusDays(2))));
        given(cityService.getCity(SEOUL_ID)).willReturn(seoul);

        List<TrashListResponse> list = trashService.listTrash(Set.of(11L, 12L), now);

        assertThat(list).extracting(TrashListResponse::tripId).containsExactly(12L);
    }

    @Test
    void 탈퇴로_지운_여행은_휴지통_복원_개별_영구_삭제가_안_된다() {
        given(tripRepository.findById(TRIP_ID)).willReturn(Optional.of(withdrawalDeleted(TRIP_ID, LocalDateTime.now())));

        assertError(() -> trashService.restore(TRIP_ID, OWNER_ID), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertError(() -> trashService.purgeTrip(TRIP_ID, OWNER_ID), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        then(participantService).should(never()).deleteParticipantsExceptOwner(anyLong());
        then(tripRepository).should(never()).deleteByTripIdAndStatus(anyLong(), any());
    }

    @Test
    void 휴지통을_비울_때_탈퇴로_지운_여행은_빼고_지운다() {
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(11L, Role.OWNER, 12L, Role.OWNER));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(withdrawalDeleted(11L, LocalDateTime.now()), trashed(12L, LocalDateTime.now())));
        given(tripRepository.deleteByTripIdAndStatus(12L, Trip.Status.TRASHED)).willReturn(1);

        trashService.emptyTrash(OWNER_ID);

        then(tripRepository).should().deleteByTripIdAndStatus(12L, Trip.Status.TRASHED);
        then(tripRepository).should(never()).deleteByTripIdAndStatus(11L, Trip.Status.TRASHED);
    }

    @Test
    void 재가입하면_탈퇴로_지운_여행만_되살리고_참여자는_연결을_끊는다() {
        LocalDateTime now = LocalDateTime.now();
        Trip withdrawn = withdrawalDeleted(11L, now.minusDays(10));
        Trip trashedBefore = trashed(12L, now.minusDays(12)); // 탈퇴 전에 이미 휴지통에 있던 여행
        given(participantService.findMyTripRoles(OWNER_ID))
                .willReturn(Map.of(11L, Role.OWNER, 12L, Role.OWNER, 13L, Role.EDITOR));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(withdrawn, trashedBefore));

        List<Long> restored = trashService.restoreForWithdrawal(OWNER_ID);

        assertThat(restored).containsExactly(11L);
        assertThat(withdrawn.getStatus()).isEqualTo(Trip.Status.ACTIVE);
        assertThat(withdrawn.getDeletedAt()).isNull();
        assertThat(withdrawn.isWithdrawalDeleted()).isFalse();
        assertThat(trashedBefore.getStatus()).isEqualTo(Trip.Status.TRASHED);
        then(participantService).should().deleteParticipantsExceptOwner(11L);
        then(participantService).should(never()).deleteParticipantsExceptOwner(12L);
        then(tripService).should(never()).countActiveTrips(anyLong()); // 탈퇴 전 상태로 돌아가는 것이라 개수 검사 없음
    }

    @Test
    void 소유한_여행이_없으면_되살릴_것도_지울_것도_없다() {
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(13L, Role.VIEWER));

        assertThat(trashService.restoreForWithdrawal(OWNER_ID)).isEmpty();
        assertThat(trashService.purgeForWithdrawal(OWNER_ID)).isEmpty();
        then(tripRepository).should(never()).findByTripIdInAndStatusOrderByDeletedAtDesc(any(), any());
    }

    @Test
    void 탈퇴_2주_뒤에는_탈퇴_삭제_여행과_탈퇴_전_휴지통_여행을_모두_영구_삭제한다() {
        LocalDateTime now = LocalDateTime.now();
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(11L, Role.OWNER, 12L, Role.OWNER));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(trashed(12L, now.minusDays(3)), withdrawalDeleted(11L, now.minusDays(14))));
        given(tripRepository.deleteByTripIdAndStatus(anyLong(), any())).willReturn(1);

        List<Long> purged = trashService.purgeForWithdrawal(OWNER_ID);

        assertThat(purged).containsExactly(11L, 12L);
        InOrder order = inOrder(notificationService, tripRepository);
        order.verify(notificationService).deleteByTripId(11L); // 여행 행보다 알림 먼저
        order.verify(tripRepository).deleteByTripIdAndStatus(11L, Trip.Status.TRASHED);
        order.verify(notificationService).deleteByTripId(12L);
        order.verify(tripRepository).deleteByTripIdAndStatus(12L, Trip.Status.TRASHED);
        then(purgeLogRepository).should(times(2)).save(any(PurgeLog.class));
        then(transactionManager).shouldHaveNoInteractions(); // 여행마다 따로 저장하지 않고 부르는 쪽 트랜잭션에서
    }

    @Test
    void 탈퇴_영구_삭제_중_실패하면_오류를_그대로_넘겨_부르는_쪽이_모두_되돌린다() {
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(11L, Role.OWNER));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L), Trip.Status.TRASHED))
                .willReturn(List.of(withdrawalDeleted(11L, LocalDateTime.now())));
        willThrow(new IllegalStateException("DB")).given(tripRepository).deleteByTripIdAndStatus(11L, Trip.Status.TRASHED);

        assertThatThrownBy(() -> trashService.purgeForWithdrawal(OWNER_ID)).isInstanceOf(IllegalStateException.class);
        then(purgeLogRepository).should(never()).save(any());
    }

    @Test
    void 재가입하면_탈퇴_전_휴지통_여행은_탈퇴_기간만큼_삭제_시각을_미뤄_남은_날이_그대로다() {
        LocalDateTime withdrawnAt = LocalDateTime.now().minusDays(10);
        Trip trashedBefore = trashed(12L, withdrawnAt.minusDays(3)); // 탈퇴 때 4일 남음
        Trip withdrawn = withdrawalDeleted(11L, withdrawnAt);
        given(participantService.findMyTripRoles(OWNER_ID)).willReturn(Map.of(11L, Role.OWNER, 12L, Role.OWNER));
        given(tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(Set.of(11L, 12L), Trip.Status.TRASHED))
                .willReturn(List.of(withdrawn, trashedBefore));

        List<Long> resumed = trashService.resumeTrashAfterRejoin(OWNER_ID, withdrawnAt);

        assertThat(resumed).containsExactly(12L);
        // 영구 삭제 예정 시각까지 다시 약 4일 남는다
        Duration left = Duration.between(LocalDateTime.now(), TrashService.purgeAt(trashedBefore));
        assertThat(left).isBetween(Duration.ofDays(4).minusMinutes(1), Duration.ofDays(4).plusMinutes(1));
        assertThat(withdrawn.getDeletedAt()).isEqualTo(withdrawnAt); // 탈퇴로 지운 여행은 건드리지 않음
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

    // 탈퇴로 지운 여행 (deletedAt에 삭제)
    private Trip withdrawalDeleted(Long tripId, LocalDateTime deletedAt) {
        Trip trip = trip(tripId);
        trip.deleteForWithdrawal(deletedAt, OWNER_ID);
        return trip;
    }

    private void assertMandatory(Method method) {
        Transactional tx = method.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.propagation()).isEqualTo(Propagation.MANDATORY);
    }

    // 저장한 영구 삭제 기록 (1개)
    private PurgeLog savedLog() {
        ArgumentCaptor<PurgeLog> captor = ArgumentCaptor.forClass(PurgeLog.class);
        then(purgeLogRepository).should().save(captor.capture());
        return captor.getValue();
    }

    private void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
