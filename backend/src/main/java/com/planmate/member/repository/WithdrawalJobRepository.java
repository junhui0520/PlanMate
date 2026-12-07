package com.planmate.member.repository;

import com.planmate.member.entity.Member;
import com.planmate.member.entity.WithdrawalJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** WITHDRAWAL_JOB (탈퇴 처리 작업) 넣기·꺼내기 */
public interface WithdrawalJobRepository extends JpaRepository<WithdrawalJob, Long> {

    /** 회원의 가장 최근 탈퇴 작업 1건 (ACC-06-04). 복원 뒤 다시 탈퇴하면 행이 여러 개라 가장 최근 것만 본다 */
    Optional<WithdrawalJob> findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(Long memberId);

    /**
     * ACC-06-04 연결 해제 결과 기록. 탈퇴 커밋 뒤·재처리 때 따로 저장한다(REQUIRES_NEW: 부르는 쪽 트랜잭션과 상관없이 바로 반영).
     * errorCode는 DONE이면 null. 바꾼 행 수를 돌려준다.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update WithdrawalJob j set j.externalUnlinkStatus = :status, j.lastErrorCode = :errorCode where j.jobId = :jobId")
    int updateUnlink(@Param("jobId") Long jobId, @Param("status") WithdrawalJob.UnlinkStatus status,
                     @Param("errorCode") String errorCode);

    /**
     * ACC-06-04 재처리 대상: 연결 해제가 PENDING·FAILED이고 MEMBER_ID가 남아 있으며 그 회원이 탈퇴 처리 중(WITHDRAWN)이고
     * 이 제공자(카카오)인 작업. 작업 ID 순
     */
    @Query("""
            select j from WithdrawalJob j
            where j.externalUnlinkStatus in :statuses
              and j.memberId in (select m.memberId from Member m where m.status = :memberStatus and m.provider = :provider)
            order by j.jobId
            """)
    List<WithdrawalJob> findUnlinkRetryTargets(@Param("statuses") Collection<WithdrawalJob.UnlinkStatus> statuses,
                                               @Param("memberStatus") Member.Status memberStatus,
                                               @Param("provider") Member.Provider provider);

    /**
     * ACC-06-03·04 탈퇴 2주 뒤 회원 정리 직전: 아직 PENDING인 연결 해제를 FAILED로 (오류 코드는 그대로).
     * 회원 행을 지우면 MEMBER_ID는 DB가 비운다(FK SET NULL). 정리 트랜잭션 안에서 부른다. 바꾼 행 수를 돌려준다
     */
    @Modifying(flushAutomatically = true)
    @Query("update WithdrawalJob j set j.externalUnlinkStatus = :failed where j.memberId = :memberId and j.externalUnlinkStatus = :pending")
    int failPendingUnlinkOf(@Param("memberId") Long memberId,
                            @Param("pending") WithdrawalJob.UnlinkStatus pending,
                            @Param("failed") WithdrawalJob.UnlinkStatus failed);
}
