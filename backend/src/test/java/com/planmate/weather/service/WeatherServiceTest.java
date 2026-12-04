package com.planmate.weather.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import com.planmate.weather.dto.WeatherResponse.Status;

/**
 * SUP-01-01 날씨 규칙 확인. Open-Meteo·B 서비스는 가짜(Mock), 시각은 바꿀 수 있는 시계로 둔다.
 * 도시 시간대는 도쿄(UTC+9). 기준 시각 2026-12-04 10:00(도쿄) = 01:00 UTC
 */
class WeatherServiceTest {

	private static final Long TRIP = 4L;
	private static final Long CITY = 7L;
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 4);

	private AccountStatusChecker account;
	private TripAccessChecker tripAccess;
	private TripService tripService;
	private CityService cityService;
	private OpenMeteoClient client;
	private MovableClock clock;
	private WeatherService service;

	@BeforeEach
	void setUp() {
		account = mock(AccountStatusChecker.class);
		when(account.requireLoginMemberId()).thenReturn(1L);
		tripAccess = mock(TripAccessChecker.class);
		tripService = mock(TripService.class);
		cityService = mock(CityService.class);
		City city = mock(City.class);
		when(city.getCityId()).thenReturn(CITY);
		when(city.getTimezone()).thenReturn("Asia/Tokyo");
		when(city.getCenterLat()).thenReturn(new BigDecimal("35.6895"));
		when(city.getCenterLng()).thenReturn(new BigDecimal("139.6917"));
		when(cityService.getCity(CITY)).thenReturn(city);
		client = mock(OpenMeteoClient.class);
		when(client.fetchDaily(any(), any(), any())).thenReturn(sixteenDays(TODAY));
		clock = new MovableClock(Instant.parse("2026-12-04T01:00:00Z"));
		service = new WeatherService(account, tripAccess, tripService, cityService, client, clock);
	}

	private void trip(LocalDate start, LocalDate end) {
		when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, start, end, "JP", CITY, "도쿄", "GOOGLE", "TRANSIT_WALK")));
	}

	// 오늘부터 16일. 기온은 반올림 확인용 소수, 강수확률은 날짜마다 다르게
	private static List<DailyWeather> sixteenDays(LocalDate from) {
		List<DailyWeather> days = new ArrayList<>();
		for (int i = 0; i < 16; i++) {
			days.add(new DailyWeather(from.plusDays(i), i == 0 ? 3 : 0, 20.5, 11.4, i * 5));
		}
		return days;
	}

	@Test
	void 일차마다_지난날_예보_16일밖으로_나눈다() {
		trip(TODAY.minusDays(1), TODAY.plusDays(16)); // 어제 ~ 17일째(16일 밖)

		WeatherResponse res = service.getTripWeather(TRIP);

		assertEquals(18, res.days().size());
		assertEquals("Open-Meteo", res.source());
		assertEquals(Status.PAST, res.days().get(0).status());
		assertNull(res.days().get(0).maxTemp()); // 지난 날짜는 값 없음
		var today = res.days().get(1);
		assertEquals(2, today.dayNo());
		assertEquals(TODAY, today.date());
		assertEquals(Status.FORECAST, today.status());
		assertEquals(3, today.weatherCode());
		assertEquals(11, today.minTemp()); // 11.4 반올림
		assertEquals(21, today.maxTemp()); // 20.5 반올림
		assertEquals(0, today.precipitationProbability());
		assertEquals(Status.FORECAST, res.days().get(16).status()); // 오늘 + 15일 = 16일째
		assertEquals(Status.NOT_YET, res.days().get(17).status()); // 오늘 + 16일
	}

	@Test
	void 같은_도시는_1시간_안에_다시_열어도_한_번만_부른다() {
		trip(TODAY, TODAY.plusDays(2));

		service.getTripWeather(TRIP);
		clock.plus(Duration.ofMinutes(59));
		service.getTripWeather(TRIP);
		verify(client, times(1)).fetchDaily(any(), any(), any());

		clock.plus(Duration.ofMinutes(1)); // 1시간이 지남 -> 다시 부름
		service.getTripWeather(TRIP);
		verify(client, times(2)).fetchDaily(any(), any(), any());
	}

	@Test
	void 예보가_필요한_날이_없으면_부르지_않는다() {
		trip(TODAY.plusDays(30), TODAY.plusDays(32)); // 모두 16일 밖
		WeatherResponse later = service.getTripWeather(TRIP);
		assertEquals(Status.NOT_YET, later.days().get(0).status());

		trip(TODAY.minusDays(5), TODAY.minusDays(3)); // 모두 지난 날짜
		WeatherResponse past = service.getTripWeather(TRIP);
		assertEquals(Status.PAST, past.days().get(2).status());

		verify(client, never()).fetchDaily(any(), any(), any());
	}

	@Test
	void 오늘은_여행_도시_시간대로_정한다() {
		// 서울·도쿄는 12/05 00:30인데 UTC는 아직 12/04
		clock.set(Instant.parse("2026-12-04T15:30:00Z"));
		trip(TODAY, TODAY.plusDays(1));

		WeatherResponse res = service.getTripWeather(TRIP);

		assertEquals(Status.PAST, res.days().get(0).status()); // 도쿄 기준 12/04는 어제
		assertEquals(Status.FORECAST, res.days().get(1).status());
	}

	@Test
	void 조회가_실패하면_날씨_오류이고_다음에_다시_부른다() {
		trip(TODAY, TODAY);
		when(client.fetchDaily(any(), any(), any())).thenThrow(new IllegalStateException("Open-Meteo 호출 실패"))
				.thenReturn(sixteenDays(TODAY));

		BusinessException e = assertThrows(BusinessException.class, () -> service.getTripWeather(TRIP));
		assertEquals(ErrorCode.WEATHER_LOAD_FAILED, e.getErrorCode());

		assertEquals(Status.FORECAST, service.getTripWeather(TRIP).days().get(0).status()); // 실패는 저장하지 않음
		verify(client, times(2)).fetchDaily(any(), any(), any());
	}

	@Test
	void 참여자가_아니면_날씨를_부르지_않는다() {
		trip(TODAY, TODAY);
		when(tripAccess.requireParticipant(TRIP, 1L)).thenThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

		BusinessException e = assertThrows(BusinessException.class, () -> service.getTripWeather(TRIP));

		assertEquals(ErrorCode.RESOURCE_NOT_ACCESSIBLE, e.getErrorCode());
		verify(client, never()).fetchDaily(any(), any(), any());
		verify(tripService, never()).findBasicInfo(anyLong());
	}

	/** 시험용 시계: 시각을 앞으로 옮길 수 있음 */
	private static final class MovableClock extends Clock {
		private Instant now;

		MovableClock(Instant now) {
			this.now = now;
		}

		void plus(Duration d) {
			now = now.plus(d);
		}

		void set(Instant instant) {
			now = instant;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			MovableClock self = this;
			return new Clock() {
				@Override
				public ZoneId getZone() {
					return zone;
				}

				@Override
				public Clock withZone(ZoneId z) {
					return self.withZone(z);
				}

				@Override
				public Instant instant() {
					return self.now;
				}
			};
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
