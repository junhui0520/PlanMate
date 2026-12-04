package com.planmate.participant.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.InviteInfoResponse;
import com.planmate.participant.dto.InviteJoinResponse;
import com.planmate.participant.dto.InviteLinkResponse;
import com.planmate.participant.dto.InviteTokenRequest;
import com.planmate.participant.service.InviteService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 초대 링크 발급·폐기 (COL-01-01·02), 초대 접속·참여 (COL-02-01·02). 약속: contracts/participant.yaml
 * - 토큰은 주소·쿼리에 넣지 않고 본문으로만 받는다(거부 로그가 요청 경로를 남김).
 * - POST /api/invites/preview만 비회원도 부른다(SecurityConfig). 나머지는 로그인 필요.
 */
@RestController
@RequiredArgsConstructor
public class InviteController {

    private final AccountStatusChecker accountStatusChecker;
    private final InviteService inviteService;

    // COL-01-01 지금 링크 (소유자). 없으면 data null
    @GetMapping("/api/trips/{tripId}/invite")
    public ApiResponse<InviteLinkResponse> getLink(@PathVariable Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(inviteService.findLink(tripId, memberId));
    }

    // COL-01-01 링크 만들기 (유효한 링크가 있으면 그대로 돌려줌)
    @PostMapping("/api/trips/{tripId}/invite")
    public ApiResponse<InviteLinkResponse> issue(@PathVariable Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(inviteService.issue(tripId, memberId));
    }

    // COL-01-02 링크 폐기 (행 삭제)
    @DeleteMapping("/api/trips/{tripId}/invite/{inviteId}")
    public ApiResponse<Void> revoke(@PathVariable Long tripId, @PathVariable Long inviteId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        inviteService.revoke(tripId, inviteId, memberId);
        return ApiResponse.ok();
    }

    // COL-02-01 초대 정보 (비회원은 제목만, 로그인하면 도시·소유자·역할까지)
    @PostMapping("/api/invites/preview")
    public ApiResponse<InviteInfoResponse> preview(@Valid @RequestBody InviteTokenRequest request) {
        return ApiResponse.ok(inviteService.preview(request.token(), accountStatusChecker.findLoginMemberId()));
    }

    // COL-02-02 참여 등록 (VIEWER)
    @PostMapping("/api/invites/join")
    public ApiResponse<InviteJoinResponse> join(@Valid @RequestBody InviteTokenRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(inviteService.join(request.token(), memberId));
    }
}
