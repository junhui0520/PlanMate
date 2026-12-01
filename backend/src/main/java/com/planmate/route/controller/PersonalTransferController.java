package com.planmate.route.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.route.dto.PersonalTransferRequest;
import com.planmate.route.dto.PersonalTransferResponse;
import com.planmate.route.service.PersonalTransferService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 나의 출발 안내 요청 받기 (RTE-04-01·04-02, RTE-05-01). 약속: contracts/route.yaml
 * 회원 ID는 로그인 정보에서만 받는다(요청 값에 회원 ID 칸이 없음 = 다른 회원 것을 요청할 수 없음).
 */
@RestController
@RequestMapping("/api/trips/{tripId}/personal-transfer")
@RequiredArgsConstructor
public class PersonalTransferController {

    private final PersonalTransferService personalTransferService;
    private final AccountStatusChecker accountStatusChecker;

    // RTE-04-02 나의 출발 안내 (본인 것만)
    @GetMapping
    public ApiResponse<PersonalTransferResponse> get(@PathVariable("tripId") Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(personalTransferService.get(tripId, memberId));
    }

    // RTE-04-01 [저장]: 출발 공항만 저장
    @PutMapping
    public ApiResponse<PersonalTransferResponse> save(@PathVariable("tripId") Long tripId,
                                                      @RequestBody PersonalTransferRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(personalTransferService.saveAirport(tripId, memberId, request));
    }

    // RTE-05-01 카카오맵 길찾기 좌표 (주소가 URL에 남지 않게 POST 본문으로 받음)
    @PostMapping("/route-points")
    public ApiResponse<PersonalTransferResponse.RoutePoints> routePoints(
            @PathVariable("tripId") Long tripId,
            @RequestBody PersonalTransferRequest.RoutePoints request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(personalTransferService.routePoints(tripId, memberId, request));
    }
}
