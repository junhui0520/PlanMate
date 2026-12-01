package com.planmate.place.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceDetailRequest;
import com.planmate.place.dto.PlaceDetailResponse;
import com.planmate.place.service.PlaceDetailViewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

/**
 * 장소 상세 요청 받기 (PLC-02-01). 약속은 contracts/place.yaml.
 * 검색(PlaceController)과 같이 여행 화면 안에서 쓰므로 여행 참여자만 열 수 있다(서비스가 B의 TripService로 확인).
 */
@RestController
@RequestMapping("/api/places")
@RequiredArgsConstructor
public class PlaceDetailController {

    private final PlaceDetailViewService placeDetailViewService;
    private final AccountStatusChecker accountStatusChecker;

    // 예: /api/places/detail?tripId=12&provider=KAKAO&placeId=26338954&name=스타벅스 서울시청점&lat=37.56653&lng=126.97794
    //     /api/places/detail?tripId=13&provider=GOOGLE&placeId=ChIJ...&sessionToken=...
    // 숫자 칸에 글자가 오면 GlobalExceptionHandler가 INVALID_INPUT(400)으로 바꾼다
    @GetMapping("/detail")
    public ApiResponse<PlaceDetailResponse> detail(
            @RequestParam(name = "tripId", required = false) Long tripId,
            @RequestParam(name = "provider", required = false) String provider,
            @RequestParam(name = "placeId", required = false) String placeId,
            @RequestParam(name = "name", required = false) String name,
            @RequestParam(name = "lat", required = false) BigDecimal lat,
            @RequestParam(name = "lng", required = false) BigDecimal lng,
            @RequestParam(name = "category", required = false) String category,
            @RequestParam(name = "sessionToken", required = false) String sessionToken) {
        // 로그인 회원 본인 (이용 제한 회원 포함). 참여 관계는 서비스에서 확인
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(placeDetailViewService.getDetail(
                new PlaceDetailRequest(tripId, provider, placeId, name, lat, lng, category, sessionToken), memberId));
    }
}
