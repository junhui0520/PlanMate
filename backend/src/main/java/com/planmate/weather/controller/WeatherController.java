package com.planmate.weather.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.weather.dto.WeatherResponse;
import com.planmate.weather.service.WeatherService;

import lombok.RequiredArgsConstructor;

/**
 * 여행지 날씨 요청 받기 (SUP-01-01). 약속: contracts/weather.yaml
 * 로그인·여행 참여자 검사는 서비스가 한다.
 */
@RestController
@RequiredArgsConstructor
public class WeatherController {

	private final WeatherService weatherService;

	// SUP-01-01 여행 일차별 날씨 (일정 화면 날짜 탭 아래)
	@GetMapping("/api/trips/{tripId}/weather")
	public ApiResponse<WeatherResponse> getTripWeather(@PathVariable Long tripId) {
		return ApiResponse.ok(weatherService.getTripWeather(tripId));
	}
}
