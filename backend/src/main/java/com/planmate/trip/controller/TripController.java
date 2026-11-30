package com.planmate.trip.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.dto.TripCreateRequest;
import com.planmate.trip.dto.TripCreateResponse;
import com.planmate.trip.dto.TripCreationCheckResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.dto.TripListResponse;
import com.planmate.trip.dto.TripPeriodChangeRequest;
import com.planmate.trip.dto.TripSearchRequest;
import com.planmate.trip.dto.TripUpdateRequest;
import com.planmate.trip.service.TripPeriodService;
import com.planmate.trip.service.TripService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 여행 생성·목록·상세·수정 요청 받기 (TRP-01~04). 약속: contracts/trip.yaml
 * 지금은 TRP-01 여행 생성, TRP-02-01 내 여행 목록, TRP-02-02 상세 진입, TRP-03-01·03 여행 정보 수정·기간 변경이 있다.
 */
@RestController
@RequestMapping("/api/trips")
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;
    private final TripPeriodService tripPeriodService;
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

    // TRP-02-02 여행 상세 진입 (여행 화면을 열 때마다 부름). /creation-check 같은 글자 주소가 먼저 맞춰진다
    // 숫자가 아니면(예: /api/trips/abc) GlobalExceptionHandler가 INVALID_INPUT(400)으로 바꾼다
    @GetMapping("/{tripId}")
    public ApiResponse<TripDetailResponse> getDetail(@PathVariable("tripId") Long tripId) {
        // 로그인 회원 본인 (이용 제한 회원도 볼 수 있음). 참여 관계는 서비스에서 확인
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(tripService.getDetail(tripId, memberId));
    }

    // TRP-03-01 여행 정보 수정 - 제목·인원 (바뀐 칸만 PATCH가 아니라, 제목·인원을 둘 다 보낸다)
    @PatchMapping("/{tripId}")
    public ApiResponse<TripDetailResponse> updateInfo(@PathVariable("tripId") Long tripId,
                                                      @Valid @RequestBody TripUpdateRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(tripService.updateInfo(tripId, memberId, request));
    }

    // TRP-03-03 기간 변경 확정 (확인 창에서 [변경]을 누른 뒤, 또는 방문 항목이 0개일 때 바로)
    @PutMapping("/{tripId}/period")
    public ApiResponse<TripDetailResponse> changePeriod(@PathVariable("tripId") Long tripId,
                                                        @Valid @RequestBody TripPeriodChangeRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(tripPeriodService.changePeriod(tripId, memberId, request));
    }
}
