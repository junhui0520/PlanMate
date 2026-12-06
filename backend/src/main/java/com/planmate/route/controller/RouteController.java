package com.planmate.route.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.route.dto.FarePreviewResponse;
import com.planmate.route.dto.FareReflectRequest;
import com.planmate.route.dto.FareReflectResponse;
import com.planmate.route.dto.TransportModeRequest;
import com.planmate.route.service.FareService;
import com.planmate.route.service.TransportModeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이동수단·구간 경로·교통비 요청 받기 (RTE-01~03). 약속: contracts/route.yaml
 * 구간 경로는 B 시간표가 서버 안에서 RouteService를 불러서 HTTP API가 없다([다시 조회]는 B의 schedule API).
 * 교통비 경비 반영(RTE-03-02): 반영 미리보기(GET)와 [반영](POST). 교통비 표시(RTE-03-01)는 구간 응답만 읽어 API가 없다.
 */
@RestController
@RequestMapping("/api/trips/{tripId}")
@RequiredArgsConstructor
public class RouteController {

    private final TransportModeService transportModeService;
    private final FareService fareService;
    private final AccountStatusChecker accountStatusChecker;

    // RTE-01-01 기본 이동수단 바꾸기 (소유자·편집 참여자). 응답 data = 바꾼 이동수단
    @PutMapping("/travel-mode")
    public ApiResponse<TransportModeRequest> changeTravelMode(@PathVariable("tripId") Long tripId,
                                                              @RequestBody TransportModeRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(new TransportModeRequest(transportModeService.change(tripId, memberId, request).name()));
    }

    // RTE-03-02 교통비 반영 미리보기 (여행 참여자). 저장하지 않는다
    @GetMapping("/fare-reflect")
    public ApiResponse<FarePreviewResponse> previewFareReflect(@PathVariable("tripId") Long tripId,
                                                               @RequestParam("dayNo") Integer dayNo) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(fareService.preview(tripId, memberId, dayNo));
    }

    // RTE-03-02 [반영] (소유자·편집 참여자). D 경비를 만들거나 금액을 바꾸고 연결을 남긴다
    @PostMapping("/fare-reflect")
    public ApiResponse<FareReflectResponse> reflectFare(@PathVariable("tripId") Long tripId,
                                                        @RequestBody FareReflectRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(fareService.reflect(tripId, memberId, request));
    }
}
