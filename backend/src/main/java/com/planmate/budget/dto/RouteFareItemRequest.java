package com.planmate.budget.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.planmate.budget.entity.BudgetItem.CalcType;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Source;

/**
 * BUD-02-02 교통비 반영으로 만들 공통 경비 한 개. 화면 요청이 아니라 C의 FareService가 서버 안에서 넘기는 값이다
 * (RTE-03-02 교통비 반영 미리보기에서 [반영]).
 *
 * @param tripId    여행 ID
 * @param memberId  [반영]을 누른 회원 (소유자·편집 참여자여야 함, 만든 사람으로 저장)
 * @param name      항목 이름 1~50자 (예: "1일차 교통비")
 * @param amount    금액 (미확인 구간은 반영하지 않으므로 필수, 0 이상, 원화 기준 1억 이하)
 * @param currency  통화 (원화·오늘 환율이 있는 통화·이 여행 도시 통화)
 * @param calcType  계산 방식: 대중교통 운임 = PER_PERSON(1인당), 자동차 통행료 = TOTAL(전체 금액)
 * @param source    출처 (C 구간의 출처: KAKAO / KAKAO_MOBILITY / GOOGLE)
 * @param fetchedAt 조회 시각 (C 구간을 받아 온 시각, 모르면 null)
 * @param fareBasis 요금 기준 (PER_PERSON 성인 1인 교통카드 / PER_VEHICLE 차량 1대)
 */
public record RouteFareItemRequest(
		Long tripId,
		Long memberId,
		String name,
		BigDecimal amount,
		String currency,
		CalcType calcType,
		Source source,
		LocalDateTime fetchedAt,
		FareBasis fareBasis) {
}
