package com.planmate.ai.controller;

import com.planmate.ai.dto.AiApplyRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiProgressResponse;
import com.planmate.ai.dto.AiRecommendRequest;
import com.planmate.ai.service.AiApplyService;
import com.planmate.ai.service.AiRequestService;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.schedule.dto.TimetableResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 추천 요청 받기 (AIT-01~07). 약속: contracts/ai.yaml
 * 지금 있는 것: 공동 후보로 일정 짜기(AIT-02, AI 없이 서버 기준 순서) + 1분 간격·중복 요청 방지·생성 중 단계(AIT-07-01),
 * 추천 적용(AIT-06-01).
 * 항목별 다시 추천(AIT-04)은 만들 때 여기에 더한다.
 */
@RestController
@RequestMapping("/api/trips/{tripId}/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiRequestService aiRequestService;
    private final AiApplyService aiApplyService;
    private final AccountStatusChecker accountStatusChecker;

    // AIT-01-01 조건 + AIT-02 공동 후보로 일정 짜기 (소유자·편집 참여자). 응답 data = 추천안(저장하지 않음)
    // AIT-07-01 같은 회원 1분 간격(429 + Retry-After), 같은 요청 식별값 한 번만
    @PostMapping("/recommendations")
    public ApiResponse<AiPlanResponse> recommend(@PathVariable("tripId") Long tripId,
                                                 @RequestBody AiRecommendRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(aiRequestService.recommend(tripId, memberId, request));
    }

    // AIT-07-01 생성 중 지금 단계 (화면이 기다리는 동안 1초마다 묻는다). 내 요청이 아니거나 끝났으면 step = null
    @GetMapping("/recommendations/progress")
    public ApiResponse<AiProgressResponse> progress(@PathVariable("tripId") Long tripId,
                                                    @RequestParam("requestKey") String requestKey) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(aiRequestService.progress(tripId, memberId, requestKey));
    }

    // AIT-06-01 [일정에 적용하기] (소유자·편집 참여자). 응답 data = 적용한 뒤의 여행 전체 시간표 (B 일정 저장 응답과 같음)
    @PostMapping("/apply")
    public ApiResponse<TimetableResponse> apply(@PathVariable("tripId") Long tripId,
                                                @RequestBody AiApplyRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(aiApplyService.apply(tripId, memberId, request));
    }
}
