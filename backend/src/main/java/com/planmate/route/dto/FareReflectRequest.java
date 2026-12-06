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

    /**
     * 구간 = 출발 방문 -> 도착 방문.
     * fromName·toName은 경비 이름("1일차 교통비 하카타역→텐진역")에만 쓰는 장소 이름(선택).
     * 구글 장소 이름은 서버에 저장하지 않아(V05) 화면이 아는 이름을 받는다. 국내(카카오)는 서버의 이름을 먼저 쓴다.
     */
    public record SegmentKey(Long fromVisitId, Long toVisitId, String fromName, String toName) {

        public SegmentKey(Long fromVisitId, Long toVisitId) {
            this(fromVisitId, toVisitId, null, null);
        }
    }
}
