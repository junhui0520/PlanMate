package com.planmate.participant.repository;

import com.planmate.participant.entity.OwnershipTransfer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** OWNERSHIP_TRANSFER (소유권 이전 요청) 넣기·꺼내기 */
public interface OwnershipTransferRepository extends JpaRepository<OwnershipTransfer, Long> {

    /** 이 여행의 이 상태 요청 (PENDING은 여행당 1개, UQ_OWNERSHIP_TRANSFER_01) */
    Optional<OwnershipTransfer> findByTripIdAndStatus(Long tripId, OwnershipTransfer.Status status);

    /** 같은 조회 + 잠금 (COL-05-01 요청: 소유자 행 → 대상 행 → 요청 행 순서로 잠근 뒤 지난 대기를 정리) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from OwnershipTransfer t where t.tripId = :tripId and t.status = :status")
    Optional<OwnershipTransfer> findByTripIdAndStatusForUpdate(@Param("tripId") Long tripId,
                                                               @Param("status") OwnershipTransfer.Status status);

    /** 요청 한 건 잠금 (COL-05-02 수락·COL-05-03 거절·취소: 겹치면 한 건만 바뀜). 잠금 순서에서 요청 행은 항상 마지막 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from OwnershipTransfer t where t.requestId = :requestId")
    Optional<OwnershipTransfer> findByIdForUpdate(@Param("requestId") Long requestId);

    /**
     * COL-05-03 무효: 이 회원이 요청자나 대상자인 이 여행의 대기 요청을 INVALID로 (나가기·내보내기·편집 → 조회).
     * 바꾼 행 수. 부르는 쪽 트랜잭션 안에서, 다른 행을 다 잠근 뒤 마지막에 부른다.
     */
    @Modifying(flushAutomatically = true)
    @Query("update OwnershipTransfer t set t.status = com.planmate.participant.entity.OwnershipTransfer.Status.INVALID,"
            + " t.resolvedAt = :now where t.tripId = :tripId"
            + " and t.status = com.planmate.participant.entity.OwnershipTransfer.Status.PENDING"
            + " and (t.fromId = :memberId or t.toId = :memberId)")
    int invalidatePendingOf(@Param("tripId") Long tripId, @Param("memberId") Long memberId, @Param("now") LocalDateTime now);

    /** ACC-06-01·03 이 회원이 보낸 대기 요청 (모든 여행). 쓸 수 있는지는 OwnershipService가 판정 */
    List<OwnershipTransfer> findByFromIdAndStatus(Long fromId, OwnershipTransfer.Status status);

    /**
     * ACC-06-03 탈퇴: 이 회원이 요청자·대상자인 대기 요청을 모든 여행에서 INVALID로 (A-P17 탈퇴 시 무효). 바꾼 행 수.
     * 탈퇴 트랜잭션에서 회원 행·여행 행(휴지통 이동)을 잠근 뒤, 공개 게시물 행보다 먼저 부른다(수락과 같은 순서).
     */
    @Modifying(flushAutomatically = true)
    @Query("update OwnershipTransfer t set t.status = com.planmate.participant.entity.OwnershipTransfer.Status.INVALID,"
            + " t.resolvedAt = :now where t.status = com.planmate.participant.entity.OwnershipTransfer.Status.PENDING"
            + " and (t.fromId = :memberId or t.toId = :memberId)")
    int invalidateAllPendingOfMember(@Param("memberId") Long memberId, @Param("now") LocalDateTime now);

    /** COL-05-03 무효: 이 여행의 대기 요청을 모두 INVALID로 (TRP-05-03 복원 때 소유자 외 참여자가 빠짐). 바꾼 행 수 */
    @Modifying(flushAutomatically = true)
    @Query("update OwnershipTransfer t set t.status = com.planmate.participant.entity.OwnershipTransfer.Status.INVALID,"
            + " t.resolvedAt = :now where t.tripId = :tripId"
            + " and t.status = com.planmate.participant.entity.OwnershipTransfer.Status.PENDING")
    int invalidateAllPending(@Param("tripId") Long tripId, @Param("now") LocalDateTime now);
}
