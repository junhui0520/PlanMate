package com.planmate.budget.controller;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.budget.dto.ExchangeRateResponse;
import com.planmate.budget.service.ExchangeRateService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;

/**
 * BUD-04-03 환율 위젯 주소 응답 모양 확인 (contracts/budget.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(ExchangeRateController.class)
class ExchangeRateControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private ExchangeRateService exchangeRateService;

	@Test
	@WithMockUser
	void 오늘_환율을_공통_응답으로_준다() throws Exception {
		given(exchangeRateService.getTodayRate(1L, "JPY")).willReturn(
				new ExchangeRateResponse("JPY", LocalDate.of(2026, 11, 27), new BigDecimal("910"), 100, new BigDecimal("9.1")));

		mockMvc.perform(get("/api/trips/1/exchange-rates/JPY"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.currency").value("JPY"))
				.andExpect(jsonPath("$.data.baseDate").value("2026-11-27"))
				.andExpect(jsonPath("$.data.unit").value(100))
				.andExpect(jsonPath("$.data.ratePerOne").value(9.1));
	}

	@Test
	@WithMockUser
	void 환율이_없으면_404_문구() throws Exception {
		given(exchangeRateService.getTodayRate(1L, "VND")).willThrow(new BusinessException(ErrorCode.EXCHANGE_RATE_NOT_FOUND));

		mockMvc.perform(get("/api/trips/1/exchange-rates/VND"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.message").value("환율 정보를 불러오지 못했어요."));
	}

	@Test
	void 로그인하지_않으면_막힌다() throws Exception {
		mockMvc.perform(get("/api/trips/1/exchange-rates/JPY"))
				.andExpect(status().isUnauthorized());
	}
}
