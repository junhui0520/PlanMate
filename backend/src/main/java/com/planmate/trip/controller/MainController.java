package com.planmate.trip.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.dto.MainResponse;
import com.planmate.trip.service.MainService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 메인 화면 데이터 (TRP-02-03). 약속: contracts/trip.yaml
 * 비회원 메인은 서버 데이터가 없어서(서비스 소개만) 이 API를 부르지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class MainController {

    private final MainService mainService;
    private final AccountStatusChecker accountStatusChecker;

    // TRP-02-03 회원 메인: 다가오는 여행 1개
    @GetMapping("/api/main")
    public ApiResponse<MainResponse> getMain() {
        // 로그인 회원 본인 (이용 제한 회원 포함)
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(mainService.getMain(memberId));
    }
}
