package com.planmate.trip.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.dto.TripCreateRequest;
import com.planmate.trip.dto.TripCreateResponse;
import com.planmate.trip.dto.TripCreationCheckResponse;
import com.planmate.trip.dto.TripListResponse;
import com.planmate.trip.dto.TripSearchRequest;
import com.planmate.trip.service.TripService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 여행 생성·목록·상세·수정 요청 받기 (TRP-01~04). 약속: contracts/trip.yaml
 * 지금은 TRP-01 여행 생성, TRP-02-01 내 여행 목록이 있다.
 */
@RestController
@RequestMapping("/api/trips")
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;
    private final AccountStatusChecker accountStatusChecker;

    // TRP-01-01 여행 생성 가능 확인 ('새 여행 만들기'를 누르면 생성 화면을 열기 전에 부름)
    @GetMapping("/creation-check")
    public ApiResponse<TripCreationCheckResponse> checkCreatable() {
        // 로그인한 정상 회원 (이용 제한 회원도 여행은 만들 수 있음)
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(tripService.checkCreatable(memberId));
    }

    // TRP-01-03 여행 생성 저장
    @PostMapping
    public ApiResponse<TripCreateResponse> create(@Valid @RequestBody TripCreateRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(tripService.create(request, memberId));
    }

    // TRP-02-01 내 여행 목록·검색 (예: /api/trips?tab=UPCOMING&q=도쿄&after=12&page=1)
    // 숫자 칸에 글자가 오면 GlobalExceptionHandler가 INVALID_INPUT(400)으로 바꾼다
    @GetMapping
    public ApiResponse<PageResponse<TripListResponse>> getMyTrips(
            @RequestParam(name = "tab", required = false) String tab,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "after", required = false) Long after,
            @RequestParam(name = "page", required = false) Integer page) {
        // 로그인 회원 본인 (이용 제한 회원도 볼 수 있음)
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(tripService.getMyTrips(new TripSearchRequest(tab, q, after, page), memberId));
    }
}