package com.planmate.participant.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.ParticipantListResponse;
import com.planmate.participant.service.ParticipantService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 여행 참여자 목록 (COL-03-01). 역할 변경·나가기·내보내기(COL-03-02·04)는 2단계에서 추가한다. 약속: contracts/participant.yaml
 */
@RestController
@RequestMapping("/api/trips/{tripId}/participants")
@RequiredArgsConstructor
public class ParticipantController {

    private final AccountStatusChecker accountStatusChecker;
    private final ParticipantService participantService;

    // COL-03-01 참여자 목록 (활성 여행의 참여자만)
    @GetMapping
    public ApiResponse<ParticipantListResponse> list(@PathVariable Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(participantService.findParticipantList(tripId, memberId));
    }
}
