package com.planmate.route.entity;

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

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * FARE_EXPENSE_LINK (교통비 반영 연결) — 교통비를 D 경비 항목에 반영한 기록 (RTE-03-02).
 * 경비 항목 하나에 연결 하나(UQ_FARE_EXPENSE_LINK_01). C가 주인이고 D는 이 표를 쓰지 않는다.
 *
 * - 일차별 합계(DAY): 여행 + 일차 + 통화로 같은 반영인지 본다. 출발·도착 방문은 비어 있다.
 * - 구간별(SEGMENT): 여행 + 출발 방문 + 도착 방문으로 같은 반영인지 본다(12/07 조장님·D 결정, 구간 ID 대신 방문 ID).
 *   일정 저장은 방문 ID를 유지하므로 순서·시간을 바꿔도 연결이 이어진다. 해외 구간(저장하지 않음)도 쓸 수 있다.
 *   방문이 지워지면 DB가 그 칸만 비운다(ON DELETE SET NULL). 경비는 남기고 화면에 "연결 구간이 바뀌었어요".
 *   둘 다 빈 연결은 같은 구간 검사에서 빠진다(값이 없어 어느 구간과도 같지 않음).
 * - 경비 항목을 지우면 DB가 이 행도 지운다(ON DELETE CASCADE, BUD-01-04).
 * - AMOUNT·CURRENCY는 반영할 때의 교통비. 다시 조회한 금액과 다르면 화면이 "반영한 교통비와 새 조회 금액이 달라요."를 묻는다.
 */
@Entity
@Table(name = "FARE_EXPENSE_LINK")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FareExpenseLink {

    /** 반영 단위 (DB설계서 허용값 DAY / SEGMENT) */
    public enum Unit { DAY, SEGMENT }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_FARE_EXPENSE_LINK_GEN")
    @SequenceGenerator(name = "SEQ_FARE_EXPENSE_LINK_GEN", sequenceName = "SEQ_FARE_EXPENSE_LINK", allocationSize = 1)
    @Column(name = "LINK_ID")
    private Long linkId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    /** 반영한 일차. 구간별은 반영할 때 출발 방문이 있던 일차(다시 반영하면 바뀜) */
    @Column(name = "DAY_NO")
    private Integer dayNo;

    @Column(name = "FROM_VISIT_ID")
    private Long fromVisitId;

    @Column(name = "TO_VISIT_ID")
    private Long toVisitId;

    @Column(name = "ITEM_ID", nullable = false, updatable = false)
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "LINK_UNIT", length = 10)
    private Unit linkUnit;

    @Column(name = "AMOUNT", nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    // CHAR(3) 통화 코드 (예: KRW). DB가 CHAR라 칸 모양을 알려 준다
    @Column(name = "CURRENCY", nullable = false, length = 3, columnDefinition = "CHAR(3)")
    private String currency;

    @Column(name = "LINKED_AT", nullable = false)
    private LocalDateTime linkedAt;

    private FareExpenseLink(Long tripId, Integer dayNo, Long fromVisitId, Long toVisitId, Long itemId, Unit linkUnit,
                            BigDecimal amount, String currency, LocalDateTime linkedAt) {
        this.tripId = tripId;
        this.dayNo = dayNo;
        this.fromVisitId = fromVisitId;
        this.toVisitId = toVisitId;
        this.itemId = itemId;
        this.linkUnit = linkUnit;
        this.amount = amount;
        this.currency = currency;
        this.linkedAt = linkedAt;
    }

    /** 일차별 합계 반영 */
    public static FareExpenseLink forDay(Long tripId, int dayNo, Long itemId, BigDecimal amount, String currency,
                                         LocalDateTime linkedAt) {
        return new FareExpenseLink(tripId, dayNo, null, null, itemId, Unit.DAY, amount, currency, linkedAt);
    }

    /** 구간별 반영 */
    public static FareExpenseLink forSegment(Long tripId, int dayNo, Long fromVisitId, Long toVisitId, Long itemId,
                                             BigDecimal amount, String currency, LocalDateTime linkedAt) {
        return new FareExpenseLink(tripId, dayNo, fromVisitId, toVisitId, itemId, Unit.SEGMENT, amount, currency,
                linkedAt);
    }

    /** 같은 일차·구간을 다시 반영: 금액·일차·반영 시각만 바꾼다(경비 항목은 D가 금액만 바꿈) */
    public void reflectAgain(int dayNo, BigDecimal amount, LocalDateTime linkedAt) {
        this.dayNo = dayNo;
        this.amount = amount;
        this.linkedAt = linkedAt;
    }

    /** 통화 코드 (CHAR(3)라 앞뒤 공백을 지움) */
    public String currencyCode() {
        return currency == null ? null : currency.strip();
    }
}
