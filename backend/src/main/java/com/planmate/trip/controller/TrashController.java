package com.planmate.trip.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.service.TrashService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 삭제·휴지통·복원 요청 받기 (TRP-05). 약속: contracts/trip.yaml
 * 지금은 TRP-05-01 여행 삭제(휴지통 이동)만 있다.
 */
@RestController
@RequestMapping("/api/trips")
@RequiredArgsConstructor
public class TrashController {

    private final TrashService trashService;
    private final AccountStatusChecker accountStatusChecker;

    // TRP-05-01 여행 삭제 = 휴지통으로 옮김 (소유자만). 성공하면 data 없음
    @DeleteMapping("/{tripId}")
    public ApiResponse<Void> moveToTrash(@PathVariable("tripId") Long tripId) {
        // 로그인 회원 (이용 제한 회원도 삭제할 수 있음)
        Long memberId = accountStatusChecker.requireLoginMemberId();
        trashService.moveToTrash(tripId, memberId);
        return ApiResponse.ok();
    }
}
