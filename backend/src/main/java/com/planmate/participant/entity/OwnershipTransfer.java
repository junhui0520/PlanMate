package com.planmate.participant.entity;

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
 * OWNERSHIP_TRANSFER (소유권 이전 요청, COL-05). schema.sql 그대로 전체 칼럼.
 * TRIP·MEMBER와 @ManyToOne으로 묶지 않고 ID 값만 들고 있는다 (AGENTS §6).
 * 대기(PENDING)는 여행당 1개(UQ_OWNERSHIP_TRANSFER_01, PENDING인 행만). 만료 시각 = 요청 시각 + 48시간(서버 계산).
 * 요청 시각 칸은 없다. 무효 사유는 기록하지 않는다(COL-05-03, 11/23 결정).
 */
@Entity
@Table(name = "OWNERSHIP_TRANSFER")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OwnershipTransfer {

    /** 요청 수명 (A-P17): 48시간 */
    public static final long VALID_HOURS = 48;

    /** 상태 (DB설계서 v9 허용값) */
    public enum Status { PENDING, ACCEPTED, CANCELED, REJECTED, EXPIRED, INVALID }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_OWNERSHIP_TRANSFER_GENERATOR")
    @SequenceGenerator(name = "SEQ_OWNERSHIP_TRANSFER_GENERATOR", sequenceName = "SEQ_OWNERSHIP_TRANSFER", allocationSize = 1)
    @Column(name = "REQUEST_ID")
    private Long requestId;

    @Column(name = "TRIP_ID", nullable = false)
    private Long tripId;

    /** 요청한 소유자 (회원 삭제 시 DB가 비움) */
    @Column(name = "FROM_ID")
    private Long fromId;

    /** 받을 참여자 (회원 삭제 시 DB가 비움) */
    @Column(name = "TO_ID")
    private Long toId;

    @Enumerated(EnumType.STRING)
    @Column(name = "STATUS", nullable = false, length = 10)
    private Status status;

    @Column(name = "EXPIRES_AT", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "RESOLVED_AT")
    private LocalDateTime resolvedAt;

    /** COL-05-01 대기 요청 만들기. 만료 시각 = now + 48시간 */
    public static OwnershipTransfer create(Long tripId, Long fromId, Long toId, LocalDateTime now) {
        OwnershipTransfer transfer = new OwnershipTransfer();
        transfer.tripId = tripId;
        transfer.fromId = fromId;
        transfer.toId = toId;
        transfer.status = Status.PENDING;
        transfer.expiresAt = now.plusHours(VALID_HOURS);
        return transfer;
    }

    public boolean isPending() {
        return status == Status.PENDING;
    }

    /** 만료 판정은 서버 시각 기준(COL-05-03): 만료 시각 이상이면 지남 */
    public boolean isExpired(LocalDateTime now) {
        return !now.isBefore(expiresAt);
    }

    /** 대기 요청 끝내기 (수락·거절·취소·만료·무효). 대기가 아니면 사용자 동작으로 생길 수 없는 상태 */
    public void resolve(Status result, LocalDateTime now) {
        if (status != Status.PENDING || result == Status.PENDING) {
            throw new IllegalStateException("대기 요청만 끝낼 수 있다");
        }
        this.status = result;
        this.resolvedAt = now;
    }
}
