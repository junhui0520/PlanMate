package com.planmate.budget.job;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.budget.service.ExchangeRateService;

/**
 * BUD-04-01 서버를 켤 때 환율 받기 확인. 은행 API·DB를 부르는 서비스는 가짜(Mock)로 둔다.
 */
class ExchangeRateSchedulerTest {

	private final ExchangeRateService service = mock(ExchangeRateService.class);

	private ExchangeRateScheduler scheduler(boolean fillOnStartup) {
		ExchangeRateScheduler scheduler = new ExchangeRateScheduler(service);
		ReflectionTestUtils.setField(scheduler, "fillOnStartup", fillOnStartup);
		return scheduler;
	}

	@Test
	void 켜져_있으면_서버를_켤_때_마지막_평일_환율을_확인한다() {
		scheduler(true).refreshOnStartup();

		verify(service).fillMissingOnStartup();
	}

	@Test
	void 꺼져_있으면_아무것도_하지_않는다() {
		scheduler(false).refreshOnStartup();

		verify(service, never()).fillMissingOnStartup();
	}

	@Test
	void 받기에_실패해도_서버_시작을_막지_않는다() {
		when(service.fillMissingOnStartup()).thenThrow(new IllegalStateException("EXCHANGE_API_KEY가 설정되지 않았습니다."));

		assertDoesNotThrow(() -> scheduler(true).refreshOnStartup());
	}

	@Test
	void 매일_11시5분_받기는_그대로() {
		scheduler(true).refreshDaily();

		verify(service).refreshTodayRates();
	}
}
