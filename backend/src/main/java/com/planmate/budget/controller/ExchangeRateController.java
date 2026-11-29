package com.planmate.budget.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.budget.dto.ExchangeRateResponse;
import com.planmate.budget.service.ExchangeRateService;
import com.planmate.common.response.ApiResponse;

import lombok.RequiredArgsConstructor;

/**
 * 환율 요청 받기 (BUD-04). 약속: contracts/budget.yaml
 * 로그인·여행 참여자 검사는 서비스가 한다.
 */
@RestController
@RequiredArgsConstructor
public class ExchangeRateController {

	private final ExchangeRateService exchangeRateService;

	// BUD-04-03 환율 위젯·BUD-01-02 1억 확인: 그 통화의 오늘 환율
	@GetMapping("/api/trips/{tripId}/exchange-rates/{currency}")
	public ApiResponse<ExchangeRateResponse> getTodayRate(@PathVariable Long tripId, @PathVariable String currency) {
		return ApiResponse.ok(exchangeRateService.getTodayRate(tripId, currency));
	}
}
