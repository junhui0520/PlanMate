package com.planmate.weather.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.entity.City;
import com.planmate.trip.service.CityService;
import com.planmate.trip.service.TripService;
import com.planmate.weather.client.OpenMeteoClient;
import com.planmate.weather.client.OpenMeteoClient.DailyWeather;
import com.planmate.weather.dto.WeatherResponse;
import com.planmate.weather.dto.WeatherResponse.Day;
import com.planmate.weather.dto.WeatherResponse.Status;

import lombok.extern.slf4j.Slf4j;

/**
 * SUP-01-01 여행지 일자별 날씨.
 * - 여행 참여자만(휴지통 여행은 막힘). 공개 화면에는 쓰지 않는다.
 * - 날씨는 DB에 저장하지 않는다. 서버 메모리에 도시별로 1시간만 들고 있다가, 1시간이 지나 누가 다시 열면 그때 새로 부른다
 *   (주기적으로 부르지 않음). 서버를 다시 켜면 비어 있다.
 * - 현지 오늘부터 16일 안은 예보, 지난 날짜는 PAST(표시 안 함), 그 뒤는 NOT_YET(안내 배지).
 *   예보가 필요한 날이 없으면 Open-Meteo를 부르지 않는다.
 */
@Slf4j
@Service
public class WeatherService {

	static final Duration CACHE_TTL = Duration.ofHours(1);
	private static final String SOURCE = "Open-Meteo";

	private final AccountStatusChecker accountStatusChecker;
	private final TripAccessChecker tripAccessChecker;
	private final TripService tripService;
	private final CityService cityService;
	private final OpenMeteoClient openMeteoClient;
	private final Clock clock;

	// 도시 ID -> (받은 시각, 하루 값들). 메모리에만 둔다.
	private final Map<Long, Cached> cache = new ConcurrentHashMap<>();

	@Autowired
	public WeatherService(AccountStatusChecker accountStatusChecker, TripAccessChecker tripAccessChecker,
			TripService tripService, CityService cityService, OpenMeteoClient openMeteoClient) {
		this(accountStatusChecker, tripAccessChecker, tripService, cityService, openMeteoClient, Clock.systemDefaultZone());
	}

	// 시험에서 시각을 바꿔 보려고 Clock을 받는 생성자
	WeatherService(AccountStatusChecker accountStatusChecker, TripAccessChecker tripAccessChecker,
			TripService tripService, CityService cityService, OpenMeteoClient openMeteoClient, Clock clock) {
		this.accountStatusChecker = accountStatusChecker;
		this.tripAccessChecker = tripAccessChecker;
		this.tripService = tripService;
		this.cityService = cityService;
		this.openMeteoClient = openMeteoClient;
		this.clock = clock;
	}

	public WeatherResponse getTripWeather(Long tripId) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		tripAccessChecker.requireParticipant(tripId, memberId);
		TripBasicInfo trip = tripService.findBasicInfo(tripId)
				.orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
		City city = cityService.getCity(trip.cityId());

		// '오늘'은 여행 도시 시간대 기준
		LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(city.getTimezone())));
		LocalDate lastForecast = today.plusDays(OpenMeteoClient.FORECAST_DAYS - 1);

		boolean needForecast = !trip.endDate().isBefore(today) && !trip.startDate().isAfter(lastForecast);
		Map<LocalDate, DailyWeather> forecast = needForecast ? forecastOf(city) : Map.of();

		List<Day> days = new ArrayList<>();
		int dayNo = 1;
		for (LocalDate date = trip.startDate(); !date.isAfter(trip.endDate()); date = date.plusDays(1), dayNo++) {
			if (date.isBefore(today)) {
				days.add(Day.empty(dayNo, date, Status.PAST));
			} else if (date.isAfter(lastForecast)) {
				days.add(Day.empty(dayNo, date, Status.NOT_YET));
			} else {
				DailyWeather w = forecast.get(date);
				days.add(w == null
						? Day.empty(dayNo, date, Status.FORECAST)
						: new Day(dayNo, date, Status.FORECAST, w.weatherCode(), round(w.minTemp()), round(w.maxTemp()),
								w.precipitationProbability()));
			}
		}
		return new WeatherResponse(tripId, SOURCE, days);
	}

	// 같은 도시를 1시간 안에 다시 열면 받아 둔 값, 아니면 Open-Meteo 호출
	private Map<LocalDate, DailyWeather> forecastOf(City city) {
		Instant now = clock.instant();
		Cached hit = cache.get(city.getCityId());
		if (hit != null && hit.fetchedAt().plus(CACHE_TTL).isAfter(now)) {
			return hit.byDate();
		}
		List<DailyWeather> fetched;
		try {
			fetched = openMeteoClient.fetchDaily(city.getCenterLat(), city.getCenterLng(), city.getTimezone());
		} catch (IllegalStateException e) {
			log.warn("날씨 조회 실패 cityId={}: {}", city.getCityId(), e.getMessage());
			throw new BusinessException(ErrorCode.WEATHER_LOAD_FAILED);
		}
		Map<LocalDate, DailyWeather> byDate = new ConcurrentHashMap<>();
		fetched.forEach(w -> byDate.put(w.date(), w));
		cache.put(city.getCityId(), new Cached(now, byDate));
		return byDate;
	}

	private static Integer round(Double value) {
		return value == null ? null : (int) Math.round(value);
	}

	private record Cached(Instant fetchedAt, Map<LocalDate, DailyWeather> byDate) {
	}
}
