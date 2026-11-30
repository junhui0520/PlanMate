package com.planmate.budget.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.planmate.budget.client.KoreaEximClient;
import com.planmate.budget.client.KoreaEximClient.KoreaEximRate;
import com.planmate.budget.dto.ExchangeRateResponse;
import com.planmate.budget.entity.ExchangeRate;
import com.planmate.budget.repository.ExchangeRateRepository;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripAccessChecker;

/**
 * BUD-04-01 환율 저장 규칙 확인. 은행 API와 DB는 가짜(Mock)로 둔다.
 */
class ExchangeRateServiceTest {

	private AccountStatusChecker account;
	private TripAccessChecker tripAccess;

	private KoreaEximClient client;
	private ExchangeRateRepository repository;
	private ExchangeRateService service;

	private static final KoreaEximRate JPY = new KoreaEximRate("JPY", 100, new BigDecimal("843.41"), "일본 옌");
	private static final KoreaEximRate USD = new KoreaEximRate("USD", 1, new BigDecimal("1343.6"), "미국 달러");

	@BeforeEach
	void setUp() {
		client = mock(KoreaEximClient.class);
		repository = mock(ExchangeRateRepository.class);
		account = mock(AccountStatusChecker.class);
		when(account.requireLoginMemberId()).thenReturn(1L);
		tripAccess = mock(TripAccessChecker.class);
		service = new ExchangeRateService(client, repository, account, tripAccess);
	}

	@Test
	void 표가_비어_있으면_거꾸로_찾아_처음_채운다() {
		when(repository.count()).thenReturn(0L);
		when(client.fetchRates(any())).thenReturn(List.of()).thenReturn(List.of(JPY, USD)); // 오늘 빈 값, 어제 발표 있음

		int saved = service.refreshTodayRates();

		assertEquals(2, saved);
		verify(client, times(2)).fetchRates(any());
		verify(repository, times(2)).save(any(ExchangeRate.class));
	}

	@Test
	void 표가_있고_오늘_빈_값이면_저장하지_않고_다시_부르지_않는다() {
		when(repository.count()).thenReturn(23L);
		when(client.fetchRates(any())).thenReturn(List.of()); // 주말·공휴일·11시 전

		int saved = service.refreshTodayRates();

		assertEquals(0, saved);
		verify(client, times(1)).fetchRates(any()); // 하루 1번만 부름
		verify(repository, never()).save(any());
	}

	@Test
	void 오늘_발표가_있으면_없는_통화만_저장한다() {
		when(repository.count()).thenReturn(23L);
		when(client.fetchRates(any())).thenReturn(List.of(JPY, USD));
		when(repository.existsById(any())).thenReturn(true, false); // JPY는 이미 있음, USD는 없음

		int saved = service.refreshTodayRates();

		assertEquals(1, saved);
		ArgumentCaptor<ExchangeRate> captor = ArgumentCaptor.forClass(ExchangeRate.class);
		verify(repository).save(captor.capture());
		assertEquals("USD", captor.getValue().getCurrency());
	}

	@Test
	void 엔화는_100엔_단위_그대로_저장한다() {
		when(repository.count()).thenReturn(23L);
		when(client.fetchRates(any())).thenReturn(List.of(JPY));
		when(repository.existsById(any())).thenReturn(false);

		service.refreshTodayRates();

		ArgumentCaptor<ExchangeRate> captor = ArgumentCaptor.forClass(ExchangeRate.class);
		verify(repository).save(captor.capture());
		assertEquals(100, captor.getValue().getUnit());
		assertEquals(0, new BigDecimal("843.41").compareTo(captor.getValue().getRate()));
	}

	@Test
	void 조회에_실패하면_예외가_나가고_저장하지_않는다() {
		when(repository.count()).thenReturn(23L);
		when(client.fetchRates(any())).thenThrow(new IllegalStateException("한국수출입은행 환율 API 호출 실패"));

		assertThrows(IllegalStateException.class, () -> service.refreshTodayRates());
		verify(repository, never()).save(any());
	}

	@Test
	void 오늘_환율은_표의_통화별_가장_최근_행이고_1단위_값도_준다() {
		when(repository.findLatestPerCurrency()).thenReturn(List.of(
				new ExchangeRate("JPY", LocalDate.of(2026, 11, 25), new BigDecimal("843.41"), 100)));

		List<ExchangeRateResponse> rates = service.getTodayRates();

		assertEquals(1, rates.size());
		assertEquals(0, new BigDecimal("8.4341").compareTo(rates.getFirst().ratePerOne()));
		verify(client, never()).fetchRates(any()); // 화면이 볼 때는 은행 API를 부르지 않음
	}

	// ---- BUD-04-03 환율 위젯 주소 ----

	@Test
	void 위젯은_그_통화의_오늘_환율을_준다_소문자도_받는다() {
		when(repository.findLatestPerCurrency()).thenReturn(List.of(
				new ExchangeRate("JPY", LocalDate.of(2026, 11, 25), new BigDecimal("910"), 100),
				new ExchangeRate("USD", LocalDate.of(2026, 11, 25), new BigDecimal("1343.6"), 1)));

		ExchangeRateResponse r = service.getTodayRate(7L, "jpy");

		assertEquals("JPY", r.currency());
		assertEquals(0, new BigDecimal("9.1").compareTo(r.ratePerOne()));
		verify(tripAccess).requireParticipant(7L, 1L); // 여행 참여자만
	}

	@Test
	void 저장된_환율이_없으면_환율_정보를_불러오지_못했어요() {
		when(repository.findLatestPerCurrency()).thenReturn(List.of());

		BusinessException e = assertThrows(BusinessException.class, () -> service.getTodayRate(7L, "VND"));

		assertEquals(ErrorCode.EXCHANGE_RATE_NOT_FOUND, e.getErrorCode());
		assertEquals("환율 정보를 불러오지 못했어요.", ErrorCode.EXCHANGE_RATE_NOT_FOUND.getMessage());
	}

	@Test
	void 통화_코드가_3자리_영문이_아니면_INVALID_INPUT() {
		BusinessException e = assertThrows(BusinessException.class, () -> service.getTodayRate(7L, "JP1"));

		assertEquals(ErrorCode.INVALID_INPUT, e.getErrorCode());
	}

	@Test
	void 참여자가_아니거나_휴지통_여행이면_막는다() {
		doThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE))
				.when(tripAccess).requireParticipant(7L, 1L);

		BusinessException e = assertThrows(BusinessException.class, () -> service.getTodayRate(7L, "JPY"));

		assertEquals(ErrorCode.RESOURCE_NOT_ACCESSIBLE, e.getErrorCode());
		verify(repository, never()).findLatestPerCurrency();
	}

	// ---- 서버를 켤 때: 마지막 평일 환율이 없으면 받기 (11:05에 서버가 꺼져 있어 놓친 날 메우기) ----
	// 2026-11-27 금, 11-28 토, 11-29 일, 11-30 월

	@Test
	void 마지막_평일_환율이_이미_있으면_은행_API를_부르지_않는다() {
		when(repository.existsByBaseDateGreaterThanEqual(LocalDate.of(2026, 11, 30))).thenReturn(true);

		int saved = service.fillMissingOnStartup(LocalDateTime.of(2026, 11, 30, 14, 0)); // 월 14:00

		assertEquals(0, saved);
		verify(client, never()).fetchRates(any());
		verify(repository, never()).save(any());
	}

	@Test
	void 마지막_평일_환율이_없으면_받아_저장한다() {
		when(repository.existsByBaseDateGreaterThanEqual(LocalDate.of(2026, 11, 30))).thenReturn(false);
		when(client.fetchRates(LocalDate.of(2026, 11, 30))).thenReturn(List.of(JPY, USD));

		int saved = service.fillMissingOnStartup(LocalDateTime.of(2026, 11, 30, 14, 0)); // 월 14:00, 11:05에 꺼져 있었음

		assertEquals(2, saved);
		ArgumentCaptor<ExchangeRate> captor = ArgumentCaptor.forClass(ExchangeRate.class);
		verify(repository, times(2)).save(captor.capture());
		assertEquals(LocalDate.of(2026, 11, 30), captor.getValue().getBaseDate());
	}

	@Test
	void 주말에_켜면_금요일_기준으로_본다() {
		when(repository.existsByBaseDateGreaterThanEqual(LocalDate.of(2026, 11, 27))).thenReturn(true);

		service.fillMissingOnStartup(LocalDateTime.of(2026, 11, 28, 15, 0)); // 토
		service.fillMissingOnStartup(LocalDateTime.of(2026, 11, 29, 9, 0)); // 일

		verify(repository, times(2)).existsByBaseDateGreaterThanEqual(LocalDate.of(2026, 11, 27));
		verify(client, never()).fetchRates(any());
	}

	@Test
	void 주말에_켰는데_금요일_환율이_없으면_거꾸로_찾아_금요일_환율을_받는다() {
		when(repository.existsByBaseDateGreaterThanEqual(LocalDate.of(2026, 11, 27))).thenReturn(false);
		when(client.fetchRates(LocalDate.of(2026, 11, 29))).thenReturn(List.of()); // 일: 빈 값
		when(client.fetchRates(LocalDate.of(2026, 11, 28))).thenReturn(List.of()); // 토: 빈 값
		when(client.fetchRates(LocalDate.of(2026, 11, 27))).thenReturn(List.of(JPY)); // 금: 발표

		int saved = service.fillMissingOnStartup(LocalDateTime.of(2026, 11, 29, 10, 0));

		assertEquals(1, saved);
		ArgumentCaptor<ExchangeRate> captor = ArgumentCaptor.forClass(ExchangeRate.class);
		verify(repository).save(captor.capture());
		assertEquals(LocalDate.of(2026, 11, 27), captor.getValue().getBaseDate());
	}

	@Test
	void 월요일_11시5분_전에_켜면_오늘이_아니라_금요일_기준() {
		when(repository.existsByBaseDateGreaterThanEqual(eq(LocalDate.of(2026, 11, 27)))).thenReturn(true);

		service.fillMissingOnStartup(LocalDateTime.of(2026, 11, 30, 9, 0)); // 월 09:00 (오늘 발표 전)

		verify(repository).existsByBaseDateGreaterThanEqual(LocalDate.of(2026, 11, 27));
		verify(client, never()).fetchRates(any());
	}

	@Test
	void 마지막_평일_계산() {
		assertEquals(LocalDate.of(2026, 11, 30), ExchangeRateService.lastWeekday(LocalDateTime.of(2026, 11, 30, 11, 5))); // 월 11:05 정각
		assertEquals(LocalDate.of(2026, 11, 27), ExchangeRateService.lastWeekday(LocalDateTime.of(2026, 11, 30, 11, 4))); // 월 11:04 → 금
		assertEquals(LocalDate.of(2026, 11, 27), ExchangeRateService.lastWeekday(LocalDateTime.of(2026, 11, 28, 12, 0))); // 토 → 금
		assertEquals(LocalDate.of(2026, 12, 1), ExchangeRateService.lastWeekday(LocalDateTime.of(2026, 12, 2, 8, 0))); // 수 08:00 → 화
	}
}
