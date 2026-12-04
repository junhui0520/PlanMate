package com.planmate.weather.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * SUP-01-01 여행 일차별 날씨. 약속: contracts/weather.yaml
 * - status: FORECAST(예보 있음) / PAST(지난 날짜, 표시 안 함) / NOT_YET(16일보다 뒤, 안내 배지)
 * - 기온은 섭씨 정수(반올림), 강수확률은 % 정수. FORECAST가 아니거나 Open-Meteo가 비워 보내면 null
 * - source: 출처 "Open-Meteo" (시간표 목록 맨 아래 "날씨 정보: Open-Meteo")
 */
public record WeatherResponse(Long tripId, String source, List<Day> days) {

	public enum Status {
		FORECAST, PAST, NOT_YET
	}

	public record Day(
			Integer dayNo,      // 1일차부터
			LocalDate date,     // 현지 날짜
			Status status,
			Integer weatherCode, // WMO 날씨 코드 (아이콘은 화면이 대응표로 정함)
			Integer minTemp,
			Integer maxTemp,
			Integer precipitationProbability) {

		public static Day empty(int dayNo, LocalDate date, Status status) {
			return new Day(dayNo, date, status, null, null, null, null);
		}
	}
}
