package com.planmate.budget.dto;

/**
 * TRP-03-01 인원 변경 안내용: 새 인원으로 내 1인 몫이 바뀌는 공통 경비 항목 수 (contracts/budget.yaml PeopleChangeCountResponse).
 * = 공통·전체 금액·금액 있음인 항목 중 새 인원으로 다시 계산되는 [여행 인원 곱하기] 항목을 뺀 수 (12/04 B 요청).
 * 1인당 항목·가격 확인 전·개인 경비는 세지 않는다. B 화면의 인원 변경 안내 n으로 쓴다.
 */
public record PeopleChangeCountResponse(
		long count) {
}
