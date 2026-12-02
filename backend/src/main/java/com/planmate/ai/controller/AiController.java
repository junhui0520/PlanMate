package com.planmate.ai.controller;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.service.AiRecommendService;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 추천 요청 받기 (AIT-01~07). 약속: contracts/ai.yaml
 * 지금 있는 것: 공동 후보로 일정 짜기(AIT-02, AI 없이 서버 기준 순서). 항목별 다시 추천·적용·상태 API는 만들 때 여기에 더한다.
 */
@RestController
@RequestMapping("/api/trips/{tripId}/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiRecommendService aiRecommendService;
    private final AccountStatusChecker accountStatusChecker;

    // AIT-01-01 조건 + AIT-02 공동 후보로 일정 짜기 (소유자·편집 참여자). 응답 data = 추천안(저장하지 않음)
    @PostMapping("/recommendations")
    public ApiResponse<AiPlanResponse> recommend(@PathVariable("tripId") Long tripId,
                                                 @RequestBody AiConditionRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(aiRecommendService.recommend(tripId, memberId, request));
    }
}
