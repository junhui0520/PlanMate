package com.planmate.trip.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.dto.TrashListResponse;
import com.planmate.trip.service.TrashService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 삭제·휴지통·복원 요청 받기 (TRP-05). 약속: contracts/trip.yaml
 * TRP-05-01 여행 삭제(휴지통 이동), 05-02 휴지통 목록, 05-03 복원, 05-05 휴지통 비우기·개별 영구 삭제.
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

    // TRP-05-02 휴지통 목록 (내가 소유자인 휴지통 여행, 삭제 시각 최신순). /trash는 /{tripId}보다 먼저 맞춰진다
    @GetMapping("/trash")
    public ApiResponse<List<TrashListResponse>> getTrash() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(trashService.getTrash(memberId));
    }

    // TRP-05-05 휴지통 비우기 (휴지통의 내 여행 전부 영구 삭제). 성공하면 data 없음. /trash는 /{tripId}보다 먼저 맞춰진다
    @DeleteMapping("/trash")
    public ApiResponse<Void> emptyTrash() {
        // 로그인 회원 (이용 제한 회원도 가능)
        Long memberId = accountStatusChecker.requireLoginMemberId();
        trashService.emptyTrash(memberId);
        return ApiResponse.ok();
    }

    // TRP-05-05 개별 영구 삭제 (휴지통 여행의 소유자만). 성공하면 data 없음
    @DeleteMapping("/trash/{tripId}")
    public ApiResponse<Void> purgeTrip(@PathVariable("tripId") Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        trashService.purgeTrip(tripId, memberId);
        return ApiResponse.ok();
    }

    // TRP-05-03 여행 복원 (휴지통 여행의 소유자만). 성공하면 data 없음
    @PostMapping("/{tripId}/restore")
    public ApiResponse<Void> restore(@PathVariable("tripId") Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        trashService.restore(tripId, memberId);
        return ApiResponse.ok();
    }
}
