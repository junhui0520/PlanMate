package com.planmate.trip.entity;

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
 * PURGE_LOG (영구 삭제 기록) — 휴지통 여행 영구 삭제 시도 기록 (TRP-05-04·05).
 * 여행이 지워진 뒤에도 남으므로 TRIP_ID에 FK가 없다.
 * 영구 삭제 뒤 백업·로그에 여행 데이터를 남기지 않으므로(11/05 결정) 여행 ID와 결과만 적는다.
 */
@Entity
@Table(name = "PURGE_LOG")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PurgeLog {

    /** 결과 (DB설계서 허용값: SUCCESS, FAIL) */
    public enum Result {
        SUCCESS, FAIL
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_PURGE_LOG_GEN")
    @SequenceGenerator(name = "SEQ_PURGE_LOG_GEN", sequenceName = "SEQ_PURGE_LOG", allocationSize = 1)
    @Column(name = "PURGE_LOG_ID")
    private Long purgeLogId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    // JPA가 NULL을 넣으면 DB 기본값(SYSTIMESTAMP)이 적용되지 않으므로 코드에서 채운다
    @Column(name = "ATTEMPTED_AT", nullable = false, updatable = false)
    private LocalDateTime attemptedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "RESULT", nullable = false, length = 10)
    private Result result;

    // 실패 이유: 오류 종류 이름만 (오류 메시지에 여행 데이터가 섞일 수 있어서 넣지 않음)
    @Column(name = "FAIL_REASON", length = 500)
    private String failReason;

    // 이 여행의 앞선 실패 횟수 (처음 시도면 0)
    @Column(name = "RETRY_COUNT", nullable = false)
    private Integer retryCount;

    private PurgeLog(Long tripId, LocalDateTime attemptedAt, Result result, String failReason, int retryCount) {
        this.tripId = tripId;
        this.attemptedAt = attemptedAt;
        this.result = result;
        this.failReason = failReason;
        this.retryCount = retryCount;
    }

    /** 영구 삭제 성공 */
    public static PurgeLog success(Long tripId, LocalDateTime attemptedAt, int retryCount) {
        return new PurgeLog(tripId, attemptedAt, Result.SUCCESS, null, retryCount);
    }

    /** 영구 삭제 실패 (다음 실행 때 다시 시도) */
    public static PurgeLog fail(Long tripId, LocalDateTime attemptedAt, String failReason, int retryCount) {
        return new PurgeLog(tripId, attemptedAt, Result.FAIL, failReason, retryCount);
    }
}
