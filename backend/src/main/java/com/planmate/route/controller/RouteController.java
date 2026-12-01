package com.planmate.route.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.route.dto.TransportModeRequest;
import com.planmate.route.service.TransportModeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이동수단·구간 경로·교통비 요청 받기 (RTE-01~03). 약속: contracts/route.yaml
 * 구간 경로는 B 시간표가 서버 안에서 RouteService를 불러서 HTTP API가 없다([다시 조회]는 B의 schedule API).
 * 교통비(RTE-03) API는 만들 때 여기에 더한다.
 */
@RestController
@RequestMapping("/api/trips/{tripId}")
@RequiredArgsConstructor
public class RouteController {

    private final TransportModeService transportModeService;
    private final AccountStatusChecker accountStatusChecker;

    // RTE-01-01 기본 이동수단 바꾸기 (소유자·편집 참여자). 응답 data = 바꾼 이동수단
    @PutMapping("/travel-mode")
    public ApiResponse<TransportModeRequest> changeTravelMode(@PathVariable("tripId") Long tripId,
                                                              @RequestBody TransportModeRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(new TransportModeRequest(transportModeService.change(tripId, memberId, request).name()));
    }
}
