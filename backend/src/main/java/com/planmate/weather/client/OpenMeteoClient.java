package com.planmate.weather.client;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * SUP-01-01 Open-Meteo 예보 API 호출 (키 없음, 서버를 거쳐 호출 11/02 결정).
 * 도시 위도·경도와 IANA 시간대를 넘기면 현지 오늘부터 16일의 하루 값을 받는다(현지 날짜 기준으로 나뉘어 옴).
 * 하루 값: 날씨 코드(WMO)·최고 기온·최저 기온·최대 강수확률. 비어 있는 값은 null.
 */
@Component
public class OpenMeteoClient {

	private static final String BASE_URL = "https://api.open-meteo.com";
	private static final String PATH = "/v1/forecast";
	private static final String DAILY = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max";
	public static final int FORECAST_DAYS = 16; // 제공 범위: 현지 오늘부터 16일 (11/02 결정)

	private final RestClient restClient;

	public OpenMeteoClient() {
		HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(Duration.ofSeconds(10));
		this.restClient = RestClient.builder().baseUrl(BASE_URL).requestFactory(requestFactory).build();
	}

	/** 현지 오늘부터 16일의 하루 값 (날짜 순). 호출·응답이 잘못되면 IllegalStateException */
	public List<DailyWeather> fetchDaily(BigDecimal lat, BigDecimal lng, String timezone) {
		Raw body;
		try {
			body = restClient.get()
					.uri(uri -> uri.path(PATH)
							.queryParam("latitude", lat.toPlainString())
							.queryParam("longitude", lng.toPlainString())
							.queryParam("timezone", timezone)
							.queryParam("daily", DAILY)
							.queryParam("forecast_days", FORECAST_DAYS)
							.build())
					.retrieve()
					.body(Raw.class);
		} catch (RestClientException e) {
			throw new IllegalStateException("Open-Meteo 호출 실패 (" + e.getClass().getSimpleName() + ")", e);
		}
		if (body == null || body.daily() == null || body.daily().time() == null) {
			throw new IllegalStateException("Open-Meteo 응답에 하루 값이 없음");
		}
		RawDaily d = body.daily();
		List<DailyWeather> days = new ArrayList<>();
		for (int i = 0; i < d.time().size(); i++) {
			days.add(new DailyWeather(
					LocalDate.parse(d.time().get(i)),
					at(d.weatherCode(), i),
					at(d.maxTemp(), i),
					at(d.minTemp(), i),
					at(d.precipitation(), i)));
		}
		return days;
	}

	private static <T> T at(List<T> list, int i) {
		return list != null && i < list.size() ? list.get(i) : null;
	}

	/** 하루 값 1개 (현지 날짜) */
	public record DailyWeather(LocalDate date, Integer weatherCode, Double maxTemp, Double minTemp, Integer precipitationProbability) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Raw(RawDaily daily) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record RawDaily(
			List<String> time,
			@JsonProperty("weather_code") List<Integer> weatherCode,
			@JsonProperty("temperature_2m_max") List<Double> maxTemp,
			@JsonProperty("temperature_2m_min") List<Double> minTemp,
			@JsonProperty("precipitation_probability_max") List<Integer> precipitation) {
	}
}
