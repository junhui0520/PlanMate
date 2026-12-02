package com.planmate.ai.dto;

/**
 * 추천 생성 중 지금 단계 (AIT-07-01). 서버 메모리에만 있고 저장하지 않는다.
 *
 * @param step 지금 단계. 그 요청이 끝났거나(성공·실패) 모르는 요청이면 null
 */
public record AiProgressResponse(Step step) {

    /** "후보 장소 확인 중 -> 이동시간 확인 중 -> 시간표 만드는 중" */
    public enum Step { CANDIDATES, TRAVEL, SCHEDULE }
}
