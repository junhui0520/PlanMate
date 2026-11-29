package com.planmate.place.entity;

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
 * API_CALL_LOG (외부 호출 기록) — C 파트의 장소 검색·AI·경로 외부 호출마다 한 줄 (PLC-01-01, AIT-07-01).
 * 검색어 원문·요청 내용은 저장하지 않는다(칸이 없음). 종류·제공자·결과·제외 건수·호출 수·응답 시간만 남긴다.
 */
@Entity
@Table(name = "API_CALL_LOG")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApiCallLog {

    /** 호출 종류 (DB설계서 v8 허용값) */
    public enum CallType {
        PLACE_SEARCH, // 장소 키워드 검색
        AUTOCOMPLETE, // 자동완성
        AI,           // AI 추천
        PLACE,        // 장소 상세·다시 조회
        ROUTE         // 구간 경로
    }

    /**
     * 제공자. DB설계서에 허용값이 없어 구간 출처(ROUTE_SEGMENT.SOURCE)와 같은 값으로 둔다.
     * AI 서비스는 저장소 문서(AGENTS_C.md)에 정해지면 추가한다. 그 전까지 AI 호출은 비워 둘 수 있다(칸이 NULL 허용).
     */
    public enum Provider {
        KAKAO, KAKAO_MOBILITY, GOOGLE
    }

    /** 결과 (DB설계서 v8 허용값) */
    public enum Result {
        OK,    // 성공
        EMPTY, // 성공했지만 결과 없음
        FAIL   // 실패(시간 초과·오류 응답 포함)
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_API_CALL_LOG_GEN")
    @SequenceGenerator(name = "SEQ_API_CALL_LOG_GEN", sequenceName = "SEQ_API_CALL_LOG", allocationSize = 1)
    @Column(name = "CALL_ID")
    private Long callId;

    @Enumerated(EnumType.STRING)
    @Column(name = "CALL_TYPE", nullable = false, length = 15)
    private CallType callType;

    @Enumerated(EnumType.STRING)
    @Column(name = "PROVIDER", length = 20)
    private Provider provider;

    @Enumerated(EnumType.STRING)
    @Column(name = "RESULT", length = 10)
    private Result result;

    // 장소 ID·좌표가 없어 목록에서 뺀 결과 수 (PLC-01-01). 검색이 아닌 호출은 비워 둔다
    @Column(name = "EXCLUDED_COUNT")
    private Integer excludedCount;

    // 이번 기록에 들어간 외부 호출 횟수 (예: 형식 오류로 1회 재시도하면 2)
    @Column(name = "CALL_COUNT")
    private Integer callCount;

    @Column(name = "RESPONSE_MS")
    private Long responseMs;

    // JPA가 NULL을 명시적으로 넣으면 DB 기본값(SYSTIMESTAMP)이 적용되지 않으므로 코드에서 채운다
    @Column(name = "CALLED_AT", nullable = false)
    private LocalDateTime calledAt;

    private ApiCallLog(CallType callType, Provider provider, Result result, Integer excludedCount,
                       Integer callCount, Long responseMs, LocalDateTime calledAt) {
        this.callType = callType;
        this.provider = provider;
        this.result = result;
        this.excludedCount = excludedCount;
        this.callCount = callCount;
        this.responseMs = responseMs;
        this.calledAt = calledAt;
    }

    /**
     * 외부 호출 한 번(재시도 포함)의 기록.
     * calledAt은 부르는 쪽이 호출을 시작할 때 DateTimeUtil.now()로 잡아서 넘긴다.
     *
     * @param excludedCount 장소 ID·좌표가 없어 뺀 결과 수. 검색이 아니면 null
     */
    public static ApiCallLog record(CallType callType, Provider provider, Result result, Integer excludedCount,
                                    int callCount, long responseMs, LocalDateTime calledAt) {
        return new ApiCallLog(callType, provider, result, excludedCount, callCount, responseMs, calledAt);
    }
}
