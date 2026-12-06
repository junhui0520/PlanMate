package com.planmate.trip.service;

import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.dto.TrashListResponse;
import com.planmate.trip.entity.PurgeLog;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.PurgeLogRepository;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 휴지통 이동·목록·복원·영구 삭제 (TRP-05).
 * TRP-05-01 휴지통 이동, 05-02 휴지통 목록, 05-03 복원, 05-04 보관 기간 만료 영구 삭제, 05-05 휴지통 비우기·개별 영구 삭제.
 * ACC-06 회원 탈퇴용 삭제·재가입 복원(A의 탈퇴 처리 안에서만 부름). 탈퇴로 지운 여행은 휴지통 목록·비우기·복원·개별 영구 삭제에서 빠진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrashService {

    // 휴지통 보관 기간 (기준값 F02, 168시간). 영구 삭제 예정 시각 = 삭제 시각 + 7일
    static final int TRASH_DAYS = 7;

    private final TripRepository tripRepository;
    private final TripAccessChecker tripAccessChecker;
    private final CityService cityService;
    private final TripService tripService;
    private final ParticipantService participantService; // TRIP_MEMBER(A 테이블)는 이 서비스로만 읽고 쓴다
    private final PurgeLogRepository purgeLogRepository;
    private final SyncService syncService; // 휴지통으로 가면 열어 둔 참여자 화면을 닫게 (COL-06-01)
    private final NotificationService notificationService; // 삭제 알림·영구 삭제 때 알림 정리 (A, SUP-03-02)
    private final PlatformTransactionManager transactionManager; // 영구 삭제는 여행 1개마다 따로 저장

    /**
     * TRP-05-01 여행 삭제 = 휴지통으로 옮기기. 소유자만 ("여행 삭제는 소유자만 할 수 있어요.").
     * 이용 제한 회원도 삭제할 수 있다(이용 제한은 커뮤니티에만 적용).
     * 휴지통으로 가면 바로:
     * - 참여자 접근 막힘: A의 TripAccessChecker가 TRASHED 여행을 거부한다
     * - 공개 게시물 노출 중단: D가 TripStatusReader로 휴지통 여부를 보고 숨긴다(공개 여부는 바꾸지 않음)
     * - 소유자·참여자의 여행 개수에서 빠짐(활성 여행만 세므로)
     */
    @Transactional
    public void moveToTrash(Long tripId, Long memberId) {
        // 활성 여행 + 지금 소유자인지 (참여자면 TRIP_DELETE_OWNER_ONLY, 이미 휴지통·없는 여행이면 RESOURCE_NOT_ACCESSIBLE)
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.TRIP_DELETE_OWNER_ONLY);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        try {
            trip.moveToTrash(DateTimeUtil.now(), memberId);
            tripRepository.flush(); // 저장 실패를 여기서 잡으려고 바로 반영
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.TRIP_DELETE_FAILED);
        }

        // 소유자를 뺀 삭제 시점 참여자 전원에게 삭제 알림 (SUP-03-02, 커밋 뒤 저장. 문구는 A 알림함이 만든다:
        //  "'{여행 제목}' 여행이 삭제됐어요. 소유자가 복원해도 다시 초대받아야 참여할 수 있어요.")
        notificationService.notifyTripDeleted(tripId, memberId);
        // 열어 둔 참여자 화면에 TRIP_ACCESS_ENDED (커밋 뒤). 지운 소유자 화면은 스스로 목록으로 간다
        syncService.endTripAccess(tripId, memberId);
    }

    /**
     * ACC-06-03 회원 탈퇴로 소유 여행 삭제. A의 탈퇴 처리(WithdrawalService.withdraw) 트랜잭션 안에서만 부른다(없으면 오류).
     * 휴지통을 거치지 않는다(TRP-05-01): 상태는 TRASHED라 참여자 접근·공개 게시물·초대 링크는 휴지통과 같이 바로 막히지만,
     * 탈퇴 삭제 표시가 있어 휴지통 목록에 보이지 않는다.
     * - 7일 자동 삭제: 소유자가 탈퇴 처리 중인 동안은 빠진다(purgeExpired의 탈퇴 회원 소유 여행 빼기)
     * - 2주 안에 재가입하면 restoreForWithdrawal, 2주가 지나면 purgeForWithdrawal(A가 부름)
     * - 활성 여행 + 지금 소유자만 (아니면 TRIP_DELETE_OWNER_ONLY / RESOURCE_NOT_ACCESSIBLE). 저장 실패는 TRIP_DELETE_FAILED
     * 참여자 알림: 휴지통 이동과 같은 삭제 알림(TRIP_DELETED, 소유자를 뺀 참여자, 커밋 뒤 저장)을 보낸다(12/7 A·B 합의)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteForWithdrawal(Long tripId, Long ownerId) {
        tripAccessChecker.requireOwner(tripId, ownerId, ErrorCode.TRIP_DELETE_OWNER_ONLY);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        try {
            trip.deleteForWithdrawal(DateTimeUtil.now(), ownerId);
            tripRepository.flush();
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.TRIP_DELETE_FAILED);
        }

        notificationService.notifyTripDeleted(tripId, ownerId);
        // 열어 둔 참여자 화면에 TRIP_ACCESS_ENDED (커밋 뒤, 휴지통 이동과 같음)
        syncService.endTripAccess(tripId, ownerId);
    }

    /**
     * ACC-06 탈퇴 후 2주 안에 재가입하면 그 회원이 탈퇴로 지운 여행을 한 번에 되살린다. 되살린 여행 ID를 돌려준다(여행 ID 순).
     * A의 재가입 처리 트랜잭션 안에서만 부른다(없으면 오류). 권한 검사는 하지 않는다(A가 본인 재가입을 확인한 뒤 부름).
     * - 대상: ownerId가 소유자이고 휴지통 상태 + 탈퇴 삭제 표시인 여행. 탈퇴 전에 이미 휴지통에 있던 여행은 휴지통에 그대로 둔다
     * - 소유자를 뺀 참여 관계는 지운다. 참여자는 다시 초대받아야 들어올 수 있다(일반 복원 TRP-05-03과 같음, 12/7 결정)
     * - 여행 개수 검사는 하지 않는다: 탈퇴 전 상태로 돌아가는 것이고, 탈퇴 처리 중에는 새 여행을 만들거나 참여할 수 없다
     * - 복원 알림 없음(일반 복원과 같음)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> restoreForWithdrawal(Long ownerId) {
        List<Long> restored = new ArrayList<>();
        for (Trip trip : ownedTrashedTrips(ownerId)) {
            if (trip.isWithdrawalDeleted()) {
                trip.restore(ownerId);
                participantService.deleteParticipantsExceptOwner(trip.getTripId());
                restored.add(trip.getTripId());
            }
        }
        return restored;
    }

    /**
     * ACC-06-03 탈퇴 2주 뒤 회원 행을 지우기 직전에, 그 회원 소유의 휴지통 여행을 모두 영구 삭제한다. 지운 여행 ID를 돌려준다(여행 ID 순).
     * 대상: 탈퇴로 지운 여행 + 탈퇴 전에 이미 휴지통에 있던 여행(둘 다 7일 자동 삭제에서 빠져 있음).
     * A의 2단계 트랜잭션 안에서만 부른다(없으면 오류). 권한 검사 없음.
     * 영구 삭제 순서는 purgeOne과 같지만(알림 삭제 -> 여행 삭제·하위 데이터 CASCADE -> 성공 기록), 여행마다 따로 저장하지 않고
     * 부르는 쪽 트랜잭션에서 함께 저장한다: 하나라도 실패하면 회원 삭제까지 모두 되돌려 다음 실행 때 다시 시도하게(반쯤 지운 상태 방지).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> purgeForWithdrawal(Long ownerId) {
        LocalDateTime attemptedAt = DateTimeUtil.now();
        List<Long> purged = new ArrayList<>();
        for (Trip trip : ownedTrashedTrips(ownerId)) {
            Long tripId = trip.getTripId();
            int retryCount = (int) purgeLogRepository.countByTripIdAndResult(tripId, PurgeLog.Result.FAIL);
            notificationService.deleteByTripId(tripId); // 여행 행보다 먼저 (purgeOne과 같은 이유)
            if (tripRepository.deleteByTripIdAndStatus(tripId, Trip.Status.TRASHED) > 0) {
                purgeLogRepository.save(PurgeLog.success(tripId, attemptedAt, retryCount));
                purged.add(tripId);
            }
        }
        return purged;
    }

    /**
     * ACC-06 재가입: 탈퇴 전에 이미 휴지통에 있던 여행은 탈퇴 기간을 7일 보관 기간에 넣지 않는다. 미룬 여행 ID를 돌려준다(여행 ID 순).
     * 삭제 시각을 (지금 - 탈퇴 시각)만큼 뒤로 미뤄서, 탈퇴할 때 남아 있던 날수가 그대로 남는다.
     * 예: 탈퇴 3일 전에 휴지통에 넣고(4일 남음) 10일 뒤 재가입하면, 재가입 시점에 다시 4일 남는다.
     * A의 재가입 처리 트랜잭션 안에서만 부른다(없으면 오류). 권한 검사 없음. 대상은 탈퇴로 지운 여행이 아닌 휴지통 여행만.
     * 재가입 처리에서 restoreForWithdrawal과 둘 다 부른다(순서 상관없음).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> resumeTrashAfterRejoin(Long ownerId, LocalDateTime withdrawnAt) {
        Duration withdrawnPeriod = Duration.between(withdrawnAt, DateTimeUtil.now());
        if (withdrawnPeriod.isNegative()) {
            return List.of();
        }
        List<Long> resumed = new ArrayList<>();
        for (Trip trip : ownedTrashedTrips(ownerId)) {
            if (!trip.isWithdrawalDeleted()) {
                trip.postponeDeletedAt(withdrawnPeriod);
                resumed.add(trip.getTripId());
            }
        }
        return resumed;
    }

    // 이 회원이 소유한 휴지통 여행(탈퇴 삭제·일반 휴지통 모두), 여행 ID 순
    private List<Trip> ownedTrashedTrips(Long ownerId) {
        Set<Long> owned = ownedTripIds(ownerId);
        if (owned.isEmpty()) {
            return List.of();
        }
        return tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(owned, Trip.Status.TRASHED).stream()
                .sorted(Comparator.comparing(Trip::getTripId))
                .toList();
    }

    /**
     * TRP-05-02 휴지통 목록. 내가 소유자이고 휴지통에 있는 여행만, 삭제 시각 최신순.
     * 보관 기간(7일)이 지난 여행은 영구 삭제 작업 전이라도 나오지 않는다.
     */
    @Transactional(readOnly = true)
    public List<TrashListResponse> getTrash(Long memberId) {
        return listTrash(ownedTripIds(memberId), DateTimeUtil.now());
    }

    // 내가 소유한 여행 ID (내 여행·역할 중 OWNER만. 활성·휴지통은 부르는 쪽이 상태로 거른다)
    private Set<Long> ownedTripIds(Long memberId) {
        return participantService.findMyTripRoles(memberId).entrySet().stream()
                .filter(entry -> entry.getValue() == TripMember.Role.OWNER)
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    // 휴지통 목록 만들기 (소유 여행 ID를 받은 뒤의 부분. 테스트에서 바로 부르려고 package-private)
    List<TrashListResponse> listTrash(Set<Long> ownedTripIds, LocalDateTime now) {
        if (ownedTripIds.isEmpty()) {
            return List.of();
        }
        Map<Long, City> cities = new HashMap<>();
        return tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(ownedTripIds, Trip.Status.TRASHED).stream()
                .filter(trip -> !trip.isWithdrawalDeleted()) // 탈퇴로 지운 여행은 휴지통에 보이지 않는다(ACC-06)
                .filter(trip -> now.isBefore(purgeAt(trip))) // 보관 기간이 남은 여행만
                .map(trip -> {
                    City city = cities.computeIfAbsent(trip.getCityId(), cityService::getCity);
                    return new TrashListResponse(trip.getTripId(), trip.getTitle(), city.getNameKo(),
                            trip.getStartDate(), trip.getEndDate(), trip.getDeletedAt(), purgeAt(trip));
                })
                .toList();
    }

    /**
     * TRP-05-03 여행 복원. 휴지통 여행의 소유자만 (이용 제한 회원도 가능).
     * - 영구 삭제 예정 시각(삭제 시각 + 7일)이 지났으면 "보관 기간이 지나 복원할 수 없어요." (작업 주기와 상관없이 예정 시각 기준)
     * - 복원하면 소유자의 활성 여행이 3개를 넘으면 복원 불가 (TRP-01-01 생성 개수 규칙과 같음)
     * - 공개 게시물은 공개 여부를 바꾸지 않았으므로 복원하면 그대로 다시 보인다(D가 상태로 판단)
     */
    @Transactional
    public void restore(Long tripId, Long memberId) {
        // 휴지통 여행 + 소유자인지 (아니면 RESOURCE_NOT_ACCESSIBLE)
        tripAccessChecker.requireOwnerOfTrashed(tripId, memberId);
        Trip trip = tripRepository.findById(tripId)
                .filter(found -> !found.isWithdrawalDeleted()) // 탈퇴로 지운 여행은 휴지통 복원 대상이 아니다
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        if (!DateTimeUtil.now().isBefore(purgeAt(trip))) {
            throw new BusinessException(ErrorCode.TRIP_RESTORE_EXPIRED);
        }
        // 휴지통 여행은 개수에 안 들어가므로, 지금 활성 여행이 이미 3개면 복원하면 4개가 된다
        // 세기 전에 회원 행을 잠가서 생성·복원이 동시에 와도 4개가 되지 않게 한다 (탈퇴 처리 중이면 ACCOUNT_UNAVAILABLE)
        participantService.lockForTripCount(memberId);
        if (tripService.countActiveTrips(memberId) >= TripService.MAX_ACTIVE_TRIPS) {
            throw new BusinessException(ErrorCode.TRIP_RESTORE_LIMIT_EXCEEDED);
        }

        trip.restore(memberId);
        // 소유자를 뺀 참여 관계 모두 삭제 (다시 참여하려면 새 초대 링크, 11/06 결정)
        // 삭제 전 초대 링크는 폐기 상태 그대로 둔다. 복원 알림은 없음
        participantService.deleteParticipantsExceptOwner(tripId);
    }

    // ===== TRP-05-04·05 영구 삭제 =====
    // 셋 다 같은 순서(purgeOne)로 지운다. 여행 1개마다 따로 저장해서, 하나가 실패해도 다른 여행은 지워진다.
    // 이 메서드들에 @Transactional을 붙이지 않는다: 붙이면 여행마다 따로 저장(REQUIRES_NEW)하는 의미가 흐려진다.

    /**
     * TRP-05-04 보관 기간이 끝난 휴지통 여행 영구 삭제 (TrashPurgeScheduler가 하루 1번).
     * 대상: 휴지통 AND 지금 >= 삭제 시각 + 7일. 소유자가 탈퇴 처리 중인 여행은 빼고 2주 뒤 회원 삭제 때 함께 지운다(ACC-06-03, A).
     * 실패한 여행은 PURGE_LOG에 남기고 휴지통 그대로 두어 다음 실행 때 다시 시도한다. 지운 여행 수를 돌려준다.
     */
    public int purgeExpired(LocalDateTime now) {
        Set<Long> withdrawnOwners = participantService.findTripIdsOwnedByWithdrawnMembers();
        int purged = 0;
        for (Trip trip : tripRepository.findByStatusAndDeletedAtLessThanEqual(Trip.Status.TRASHED, now.minusDays(TRASH_DAYS))) {
            if (!withdrawnOwners.contains(trip.getTripId()) && purgeOne(trip.getTripId())) {
                purged++;
            }
        }
        return purged;
    }

    /**
     * TRP-05-05 휴지통 비우기: 휴지통의 내 여행(소유자) 전부 영구 삭제. 보관 기간이 남아 있어도 바로 지운다.
     * 확인 창이 떠 있는 사이 이미 영구 삭제된 여행은 목록에 없으니 건너뛴다.
     * 하나라도 실패하면 "휴지통을 비우지 못했어요. 다시 시도해 주세요." (지워진 여행은 그대로, 다시 시도하면 남은 것만 이어서 삭제)
     */
    public void emptyTrash(Long memberId) {
        Set<Long> owned = ownedTripIds(memberId);
        if (owned.isEmpty()) {
            return;
        }
        boolean allPurged = true;
        for (Trip trip : tripRepository.findByTripIdInAndStatusOrderByDeletedAtDesc(owned, Trip.Status.TRASHED)) {
            if (!trip.isWithdrawalDeleted()) { // 휴지통에 보이지 않는 탈퇴 삭제 여행은 비우기에서 뺀다
                allPurged &= purgeOne(trip.getTripId());
            }
        }
        if (!allPurged) {
            throw new BusinessException(ErrorCode.TRASH_EMPTY_FAILED);
        }
    }

    /**
     * TRP-05-05 개별 영구 삭제: 휴지통 여행의 소유자만 (아니면 RESOURCE_NOT_ACCESSIBLE). 보관 기간이 남아 있어도 바로 지운다.
     * 실패하면 "삭제하지 못했어요. 다시 시도해 주세요."
     */
    public void purgeTrip(Long tripId, Long memberId) {
        tripAccessChecker.requireOwnerOfTrashed(tripId, memberId);
        if (tripRepository.findById(tripId).map(Trip::isWithdrawalDeleted).orElse(false)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE); // 휴지통에 보이지 않는 탈퇴 삭제 여행
        }
        if (!purgeOne(tripId)) {
            throw new BusinessException(ErrorCode.TRIP_PURGE_FAILED);
        }
    }

    /*
     * 여행 1개 영구 삭제 (세 기능 공통 순서). 성공·건너뜀이면 true, 실패면 false.
     * 1) 이 여행을 대상으로 한 알림 삭제 (A) 2) 여행 삭제 -> 하위 데이터는 DB ON DELETE CASCADE 3) 성공 기록. 1~3을 한 번에 저장한다.
     * 실패하면 여기까지 지운 것은 모두 취소되고, 실패 기록만 따로 저장한다.
     * 그사이 복원됐거나 이미 지워진 여행(지운 행 0개)은 기록 없이 건너뛴다.
     */
    boolean purgeOne(Long tripId) {
        LocalDateTime attemptedAt = DateTimeUtil.now();
        int retryCount = (int) purgeLogRepository.countByTripIdAndResult(tripId, PurgeLog.Result.FAIL);
        try {
            inNewTransaction().executeWithoutResult(status -> {
                // 이 여행을 대상으로 한 알림을 먼저 지운다(SUP-03-02). 여행 행을 지우면 DB가 알림의 TRIP_ID를 비워서 못 찾는다
                // (그사이 복원된 여행이면 지난 알림만 지워지고 여행은 그대로라 문제없음)
                notificationService.deleteByTripId(tripId);
                int deleted = tripRepository.deleteByTripIdAndStatus(tripId, Trip.Status.TRASHED);
                if (deleted > 0) {
                    purgeLogRepository.save(PurgeLog.success(tripId, attemptedAt, retryCount));
                }
            });
            return true;
        } catch (RuntimeException e) {
            // 운영 로그에도 여행 데이터는 남기지 않는다(여행 ID와 오류 종류만)
            String reason = e.getClass().getSimpleName();
            log.warn("여행 영구 삭제 실패 tripId={} reason={}", tripId, reason);
            try {
                inNewTransaction().executeWithoutResult(status ->
                        purgeLogRepository.save(PurgeLog.fail(tripId, attemptedAt, reason, retryCount)));
            } catch (RuntimeException logError) {
                log.error("영구 삭제 실패 기록을 남기지 못함 tripId={}", tripId);
            }
            return false;
        }
    }

    // 여행 1개마다 따로 저장 (앞에서 실패해도 다음 여행은 지울 수 있게)
    private TransactionTemplate inNewTransaction() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    // 영구 삭제 예정 시각 = 삭제 시각 + 7일 (11/23 결정, 따로 저장하지 않음)
    static LocalDateTime purgeAt(Trip trip) {
        return trip.getDeletedAt().plusDays(TRASH_DAYS);
    }
}
