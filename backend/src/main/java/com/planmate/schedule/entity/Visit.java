package com.planmate.schedule.entity;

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

/**
 * VISIT (방문 항목) — 일정표의 방문 하나 (SCH-01~06).
 * 시간은 여행지 현지 시각 그대로 저장한다(시간대 변환 없음). 방문시간 "HH:mm" 00:00~23:55, 5분 단위.
 * VERSION은 저장할 때마다 직접 +1 한다(@Version 쓰지 않음, 덮어쓰기 판정에 쓰지 않음, 전파·AI 적용 확인용, AGENTS_B §4).
 * 메모(VISIT_MEMO)는 방문 항목을 지우면 DB가 함께 지운다(ON DELETE CASCADE).
 * 만들기·바꾸기는 일정 저장(ScheduleSaveService, SCH-06-01)에서만 한다. 값 검사는 서비스에서 끝낸 뒤 부른다.
 */
@Entity
@Table(name = "VISIT")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Visit {

    /** 고정 상태 (DB설계서 허용값: NONE, DATE, TIME). TIME = 방문시간 + 체류시간 고정 (SCH-04-02) */
    public enum PinType {
        NONE, DATE, TIME
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_VISIT_GEN")
    @SequenceGenerator(name = "SEQ_VISIT_GEN", sequenceName = "SEQ_VISIT", allocationSize = 1)
    @Column(name = "VISIT_ID")
    private Long visitId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    // 어떤 공동 후보로 만든 방문인지 (후보를 지우면 DB가 방문도 지운다)
    @Column(name = "CANDIDATE_ID", nullable = false, updatable = false)
    private Long candidateId;

    // 일차 1~N. 같은 일차·같은 방문시간이면 방문 ID 순서
    @Column(name = "DAY_NO", nullable = false)
    private Integer dayNo;

    // 방문시간 "HH:mm" (현지)
    @Column(name = "START_TIME", nullable = false, length = 5)
    private String startTime;

    // 체류시간(분) 10~720, 5분 단위
    @Column(name = "STAY_MINUTES", nullable = false)
    private Integer stayMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "PIN_TYPE", nullable = false, length = 5)
    private PinType pinType;

    @Column(name = "VERSION", nullable = false)
    private Integer version;

    private Visit(Long tripId, Long candidateId, Integer dayNo, String startTime, Integer stayMinutes) {
        this.tripId = tripId;
        this.candidateId = candidateId;
        this.dayNo = dayNo;
        this.startTime = startTime;
        this.stayMinutes = stayMinutes;
        this.pinType = PinType.NONE; // 처음은 고정 안 함 (SCH-02-01)
        this.version = 1;            // 처음 버전 1
    }

    /** SCH-02-01 방문 항목 추가 (같은 장소 반복 방문도 새 행) */
    public static Visit create(Long tripId, Long candidateId, Integer dayNo, String startTime, Integer stayMinutes) {
        return new Visit(tripId, candidateId, dayNo, startTime, stayMinutes);
    }

    /** SCH-03-01·SCH-04-01·SCH-04-02 일차·방문시간·체류시간·고정 바꾸기. 버전 +1 (다른 참여자 값도 덮어씀, COL-06-02) */
    public void change(Integer dayNo, String startTime, Integer stayMinutes, PinType pinType) {
        this.dayNo = dayNo;
        this.startTime = startTime;
        this.stayMinutes = stayMinutes;
        this.pinType = pinType;
        this.version = this.version + 1;
    }

    /** 고정 상태가 NONE이 아닌지 (날짜 고정·시간 고정 항목은 삭제 불가, SCH-02-01) */
    public boolean isPinned() {
        return pinType != PinType.NONE;
    }
}
