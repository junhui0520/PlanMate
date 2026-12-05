package com.planmate.participant.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.ParticipantListResponse;
import com.planmate.participant.dto.ParticipantRoleRequest;
import com.planmate.participant.service.ParticipantLeaveService;
import com.planmate.participant.service.ParticipantService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 여행 참여자 목록 (COL-03-01), 역할 변경 (COL-03-02), 나가기 (COL-04-01), 내보내기 (COL-04-02).
 * 약속: contracts/participant.yaml. 역할 변경·내보내기는 저장이 끝난 뒤 바뀐 목록을 다시 읽어 돌려준다.
 */
@RestController
@RequestMapping("/api/trips/{tripId}/participants")
@RequiredArgsConstructor
public class ParticipantController {

    private final AccountStatusChecker accountStatusChecker;
    private final ParticipantService participantService;
    private final ParticipantLeaveService participantLeaveService;

    // COL-03-01 참여자 목록 (활성 여행의 참여자만)
    @GetMapping
    public ApiResponse<ParticipantListResponse> list(@PathVariable Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(participantService.findParticipantList(tripId, memberId));
    }

    // COL-03-02 역할 변경 (소유자만, 편집 ↔ 조회) → 바뀐 목록
    @PatchMapping("/{memberId}/role")
    public ApiResponse<ParticipantListResponse> changeRole(@PathVariable Long tripId, @PathVariable("memberId") Long targetMemberId,
                                                           @Valid @RequestBody ParticipantRoleRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        participantService.changeRole(tripId, targetMemberId, request.role(), memberId);
        return ApiResponse.ok(participantService.findParticipantList(tripId, memberId));
    }

    // COL-04-01 나가기 (편집·조회 참여자 본인). '/me'가 '/{memberId}'보다 먼저 맞는다(글자 그대로인 경로 우선)
    @DeleteMapping("/me")
    public ApiResponse<Void> leave(@PathVariable Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        participantLeaveService.leave(tripId, memberId);
        return ApiResponse.ok();
    }

    // COL-04-02 내보내기 (소유자만) → 바뀐 목록
    @DeleteMapping("/{memberId}")
    public ApiResponse<ParticipantListResponse> kick(@PathVariable Long tripId, @PathVariable("memberId") Long targetMemberId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        participantLeaveService.kick(tripId, targetMemberId, memberId);
        return ApiResponse.ok(participantService.findParticipantList(tripId, memberId));
    }
}
