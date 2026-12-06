package com.planmate.route.dto;

/**
 * RTE-03-02 [반영] 결과: 새로 만든 경비 수, 금액을 바꾼 경비 수, 이미 반영돼 있어 그대로 둔 수.
 * 화면은 만들거나 바꾼 것이 있으면 "경비에 반영 완료"를 보인다.
 */
public record FareReflectResponse(int created, int updated, int skipped) {
}
