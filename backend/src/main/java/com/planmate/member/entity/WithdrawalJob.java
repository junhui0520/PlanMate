package com.planmate.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * WITHDRAWAL_JOB (탈퇴 처리 작업, ACC-06-03·04). schema.sql 그대로 전체 칼럼.
 * 회원 행이 지워지면 MEMBER_ID는 DB가 비운다. 재시도 횟수·다음 재시도 시각은 기록하지 않는다(11/23 결정).
 */
@Entity
@Table(name = "WITHDRAWAL_JOB")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WithdrawalJob {

    /** 내부 탈퇴 처리 상태 (DB설계서 v9 허용값) */
    public enum Status { RUNNING, DONE, FAILED }

    /** 소셜 연결 해제 상태 (DB설계서 v9 허용값). 이메일 회원은 NOT_NEEDED */
    public enum UnlinkStatus { NOT_NEEDED, PENDING, DONE, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_WITHDRAWAL_JOB_GENERATOR")
    @SequenceGenerator(name = "SEQ_WITHDRAWAL_JOB_GENERATOR", sequenceName = "SEQ_WITHDRAWAL_JOB", allocationSize = 1)
    @Column(name = "JOB_ID")
    private Long jobId;

    @Column(name = "MEMBER_ID")
    private Long memberId;

    @Enumerated(EnumType.STRING)
    @Column(name = "STATUS", nullable = false, length = 20)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(name = "EXTERNAL_UNLINK_STATUS", length = 20)
    private UnlinkStatus externalUnlinkStatus;

    @Column(name = "LAST_ERROR_CODE", length = 50)
    private String lastErrorCode;

    @Column(name = "REQUESTED_AT", nullable = false)
    private LocalDateTime requestedAt;

    @Column(name = "COMPLETED_AT")
    private LocalDateTime completedAt;

    /**
     * ACC-06-03 내부 탈퇴 처리가 한 트랜잭션에서 모두 끝난 기록: STATUS DONE·완료 시각.
     * 소셜 회원의 연결 해제는 ACC-06-04(2단계)가 이어서 하므로 PENDING, 이메일 회원은 NOT_NEEDED.
     */
    public static WithdrawalJob completed(Long memberId, boolean socialMember, LocalDateTime now) {
        WithdrawalJob job = new WithdrawalJob();
        job.memberId = memberId;
        job.status = Status.DONE;
        job.externalUnlinkStatus = socialMember ? UnlinkStatus.PENDING : UnlinkStatus.NOT_NEEDED;
        job.requestedAt = now;
        job.completedAt = now;
        return job;
    }

    /**
     * A-U02 탈퇴 후 2주 안 재가입 복원: 아직 끝나지 않은 연결 해제(PENDING·FAILED)는 더 하지 않는다 → NOT_NEEDED (ACC-06-04).
     * 이미 해제된 DONE은 그대로 둔다(다시 소셜 로그인하면 제공자에 다시 연결됨).
     */
    public void cancelUnlinkForRejoin() {
        if (externalUnlinkStatus == UnlinkStatus.PENDING || externalUnlinkStatus == UnlinkStatus.FAILED) {
            externalUnlinkStatus = UnlinkStatus.NOT_NEEDED;
            lastErrorCode = null;
        }
    }
}
