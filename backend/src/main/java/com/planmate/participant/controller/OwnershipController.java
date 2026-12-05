package com.planmate.participant.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.OwnershipTransferRequest;
import com.planmate.participant.dto.OwnershipTransferResponse;
import com.planmate.participant.service.OwnershipService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 소유권 이전 요청·수락·취소·거절 (COL-05). 약속: contracts/participant.yaml
 * 지금 요청 보기·새 요청은 여행 주소, 수락·거절·취소는 요청 ID 주소(ACC-06-01 탈퇴 화면 [요청 취소]에서도 같은 API).
 */
@RestController
@RequiredArgsConstructor
public class OwnershipController {

    private final AccountStatusChecker accountStatusChecker;
    private final OwnershipService ownershipService;

    // 지금 대기 중인 요청 (요청자·대상자에게만, 아니면 data null)
    @GetMapping("/api/trips/{tripId}/ownership-transfer")
    public ApiResponse<OwnershipTransferResponse> findPending(@PathVariable Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(ownershipService.findPending(tripId, memberId));
    }

    // COL-05-01 소유권 이전 요청 (소유자)
    @PostMapping("/api/trips/{tripId}/ownership-transfer")
    public ApiResponse<OwnershipTransferResponse> request(@PathVariable Long tripId,
                                                          @Valid @RequestBody OwnershipTransferRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(ownershipService.request(tripId, request.targetMemberId(), memberId));
    }

    // COL-05-02 수락 (요청 대상자)
    @PostMapping("/api/ownership-transfers/{requestId}/accept")
    public ApiResponse<Void> accept(@PathVariable Long requestId) {
        ownershipService.accept(requestId, accountStatusChecker.requireLoginMemberId());
        return ApiResponse.ok();
    }

    // COL-05-03 거절 (요청 대상자)
    @PostMapping("/api/ownership-transfers/{requestId}/reject")
    public ApiResponse<Void> reject(@PathVariable Long requestId) {
        ownershipService.reject(requestId, accountStatusChecker.requireLoginMemberId());
        return ApiResponse.ok();
    }

    // COL-05-03 취소 (요청한 소유자)
    @PostMapping("/api/ownership-transfers/{requestId}/cancel")
    public ApiResponse<Void> cancel(@PathVariable Long requestId) {
        ownershipService.cancel(requestId, accountStatusChecker.requireLoginMemberId());
        return ApiResponse.ok();
    }
}
