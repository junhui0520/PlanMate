package com.planmate.route.dto;

import com.planmate.route.entity.FareExpenseLink;

import java.util.List;

/**
 * RTE-03-02 [반영] 요청. 금액은 보내지 않는다: 서버가 지금 시간표의 교통비로 다시 계산한다(확인한 금액만 반영).
 *
 * @param dayNo           일차
 * @param unit            DAY(일차별 합계) / SEGMENT(구간별)
 * @param segments        구간별일 때 고른 구간(출발·도착 방문 ID). 일차별이면 비움
 * @param updateReflected 이미 반영된 일차·구간을 새 금액으로 바꿀지. false면 그 일차·구간은 건너뛴다
 */
public record FareReflectRequest(Integer dayNo, FareExpenseLink.Unit unit, List<SegmentKey> segments,
                                 Boolean updateReflected) {

    /** 구간 = 출발 방문 -> 도착 방문 */
    public record SegmentKey(Long fromVisitId, Long toVisitId) {
    }
}
