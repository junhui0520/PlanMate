package com.planmate.ai.dto;

/**
 * 추천 요청 (AIT-01-01 조건 + AIT-07-01 요청 식별값). 약속은 contracts/ai.yaml.
 *
 * @param requestKey 추천 요청 하나에 화면이 한 번 만든 값(UUID). 같은 값은 한 번만 처리하고, 생성 중 단계 확인에도 쓴다
 * @param condition  추천 조건 (저장하지 않음)
 */
public record AiRecommendRequest(String requestKey, AiConditionRequest condition) {
}
