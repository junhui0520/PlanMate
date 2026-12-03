package com.planmate.budget.dto;

/**
 * TRP-03-01 인원 변경 안내용: 새 인원으로 금액이 다시 계산되는 공통 경비 항목 수 (contracts/budget.yaml PeopleChangeCountResponse).
 * = 1인당 금액 항목 + 예산 기준 계산에서 [여행 인원 곱하기]를 고른 항목(새 총액이 1억을 넘어 그대로 두는 항목은 뺌).
 * B 화면이 "1인 기준 경비 항목 n개의 금액이 다시 계산돼요."의 n으로 쓴다.
 */
public record PeopleChangeCountResponse(
		long count) {
}
