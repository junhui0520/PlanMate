package com.planmate.budget.job;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.planmate.budget.service.ExchangeRateService;
import com.planmate.common.util.DateTimeUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * BUD-04-01 매일 오전 11시 이후 한국수출입은행 환율을 1번 받아 저장한다.
 * 실패하면 예외가 그대로 나가 Spring이 로그를 남기고, 저장하지 않으므로 직전 환율을 쓴다(다음 날 다시 조회).
 * 서버를 켤 때도 1번: 마지막 평일 환율이 없으면 받는다(11:05에 서버가 꺼져 있어 놓친 날을 메움).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExchangeRateScheduler {

	private final ExchangeRateService exchangeRateService;

	// 서버를 켤 때 마지막 평일 환율이 없으면 받을지 (기본 켜짐)
	// 테스트는 src/test/resources/application.properties에서 끈다(은행 API·DB를 건드리지 않게).
	// 끄는 법: bootRun --args='--spring.profiles.active=local --planmate.budget.exchange-rate.fill-on-startup=false'
	@Value("${planmate.budget.exchange-rate.fill-on-startup:true}")
	private boolean fillOnStartup;

	// 매일 11:05 (한국 시간). 발표가 11시 무렵이라 5분 여유
	@Scheduled(cron = "0 5 11 * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
	public void refreshDaily() {
		exchangeRateService.refreshTodayRates();
	}

	// 서버가 다 켜진 뒤 1번: 마지막 평일 환율이 없으면 받아 저장
	// 실패해도(키 없음·은행 API 오류 등) 서버는 그대로 켜 둔다. 직전 환율을 쓰고 11:05에 다시 받는다.
	@EventListener(ApplicationReadyEvent.class)
	public void refreshOnStartup() {
		if (!fillOnStartup) {
			return;
		}
		try {
			exchangeRateService.fillMissingOnStartup();
		} catch (RuntimeException e) {
			log.warn("서버 시작 때 환율을 받지 못함, 직전 환율을 씀: {}", e.getMessage());
		}
	}

}
