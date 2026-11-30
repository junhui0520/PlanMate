package com.planmate.place.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceSearchRequest;
import com.planmate.place.dto.PlaceSearchResponse;
import com.planmate.place.dto.PlaceSuggestion;
import com.planmate.place.dto.RecommendedStayResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.place.service.PlaceSearchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/**
 * 장소 검색·상세 요청 받기 (PLC-01·02). 약속은 contracts/place.yaml.
 * 검색은 여행 화면(후보 탭)에서 쓰므로 여행 참여자만 할 수 있다(서비스가 B의 TripService로 확인).
 */
@RestController
@RequestMapping("/api/places")
@RequiredArgsConstructor
public class PlaceController {

    private final PlaceSearchService placeSearchService;
    private final PlaceDetailService placeDetailService;
    private final AccountStatusChecker accountStatusChecker;

    // PLC-01-01 키워드 검색 (예: /api/places/search?tripId=12&q=카페&cursor=2)
    // 숫자 칸에 글자가 오면 GlobalExceptionHandler가 INVALID_INPUT(400)으로 바꾼다
    @GetMapping("/search")
    public ApiResponse<PlaceSearchResponse> search(
            @RequestParam(name = "tripId", required = false) Long tripId,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "lat", required = false) BigDecimal lat,
            @RequestParam(name = "lng", required = false) BigDecimal lng) {
        // 로그인 회원 본인 (이용 제한 회원 포함). 참여 관계는 서비스에서 확인
        // TODO(팀 확인): 기능정의서 권한은 "모든 사용자(비회원 포함)", 입력값은 "여행 ID 또는 도시 ID". 비회원·도시 ID 검색은 쓰는 화면이 정해지면 더한다
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(placeSearchService.search(new PlaceSearchRequest(tripId, q, cursor, lat, lng), memberId));
    }

    // PLC-01-01 자동완성 (예: /api/places/autocomplete?tripId=12&q=스타&sessionToken=...)
    @GetMapping("/autocomplete")
    public ApiResponse<List<PlaceSuggestion>> autocomplete(
            @RequestParam(name = "tripId", required = false) Long tripId,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "sessionToken", required = false) String sessionToken) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(placeSearchService.autocomplete(tripId, q, sessionToken, memberId));
    }

    // PLC-02-01 카테고리별 권장 체류시간 7개 (장소 상세 "권장 체류 90분"·일정 추가 기본 체류시간).
    // 기준 데이터라 화면이 한 번 받아 두고 쓴다. 숙소·교통은 stayMinutes = null
    @GetMapping("/recommended-stays")
    public ApiResponse<List<RecommendedStayResponse>> recommendedStays() {
        return ApiResponse.ok(placeDetailService.getRecommendedStays());
    }
}
