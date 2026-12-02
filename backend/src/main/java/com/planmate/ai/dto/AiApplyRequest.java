package com.planmate.ai.dto;

/**
 * 추천 적용 요청 (AIT-06-01). 약속은 contracts/ai.yaml.
 * 서버는 추천안을 저장하지 않으므로 화면이 받은 추천안(생성 기준 상태 포함)을 그대로 다시 보낸다.
 *
 * @param requestKey 요청 식별값(64자 이하). 추천안 하나에 한 번 만든다. [다시 시도]도 같은 값 -> 같은 추천안은 한 번만 적용
 * @param confirmed  '확인 필요' 경고 아래 "위 내용을 확인했어요"를 체크했는지 (확인 필요 추천안은 true여야 적용)
 * @param plan       추천 요청(POST /ai/recommendations)으로 받은 추천안 그대로
 */
public record AiApplyRequest(
        String requestKey,
        boolean confirmed,
        AiPlanResponse plan) {
}
