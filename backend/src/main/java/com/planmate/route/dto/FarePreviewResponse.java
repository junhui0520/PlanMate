package com.planmate.route.dto;

import com.planmate.route.entity.RouteSegment.FareBasis;

import java.math.BigDecimal;
import java.util.List;

/**
 * RTE-03-02 교통비 반영 미리보기 (한 일차). 약속: contracts/route.yaml FarePreview
 * 서버가 지금 시간표의 그 일차 구간으로 계산한다(저장하지 않음, 경비 총액은 바뀌지 않음).
 *
 * @param dayNo                일차
 * @param dayUnitAvailable     [일차별 합계]를 고를 수 있는지: 확인된 요금이 있고, 그 일차가 구간별로 반영돼 있지 않음
 * @param segmentUnitAvailable [구간별]을 고를 수 있는지: 요금이 확인된 구간이 있고, 그 일차가 일차별 합계로 반영돼 있지 않음
 * @param dayTotals            일차별 합계 (통화별 한 줄, 요금이 확인된 구간만 더함)
 * @param segments             그 일차의 모든 구간 (시간표 순서)
 * @param unknownCount         요금 미확인 구간 수 -> "미확인 n건은 직접 입력해 주세요"
 * @param changedLinks         이 일차에 구간별로 반영했는데 그 구간이 지금 없음 -> "연결 구간이 바뀌었어요"
 */
public record FarePreviewResponse(
        Integer dayNo,
        boolean dayUnitAvailable,
        boolean segmentUnitAvailable,
        List<DayTotal> dayTotals,
        List<SegmentFare> segments,
        int unknownCount,
        List<ChangedLink> changedLinks
) {

    /** 구간 요금 종류: 확인된 요금 / 도보(실제 무료 0원, 반영할 것 없음) / 미확인(반영 안 함) */
    public enum FareKind { FARE, FREE, UNKNOWN }

    /**
     * 일차별 합계 한 줄 (통화 하나).
     * fareBasis: PER_PERSON = 1인 금액(경비 '1인당'), PER_VEHICLE = 전체 금액(경비 '전체 금액')
     */
    public record DayTotal(String currency, BigDecimal amount, FareBasis fareBasis, Reflected reflected) {
    }

    /** 구간 하나. FARE일 때만 금액·통화·요금 기준이 있다 */
    public record SegmentFare(Long fromVisitId, Long toVisitId, FareKind kind, BigDecimal amount, String currency,
                              FareBasis fareBasis, Reflected reflected) {
    }

    /** 이미 반영한 경비 (없으면 null). 금액이 지금 교통비와 다르면 화면이 바꿀지 묻는다 */
    public record Reflected(Long itemId, BigDecimal amount, String currency) {
    }

    /** 연결 구간이 바뀐 반영 (경비는 자동으로 지우지 않음) */
    public record ChangedLink(Long itemId, BigDecimal amount, String currency) {
    }
}
