package com.planmate.savedplace.job;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.savedplace.service.SavedPlaceService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * V05 보관함 구글 장소의 위경도를 담은 지 30일이 지나면 하루 1번 비운다(PLC-04-01).
 * SAVED_PLACE에 조회 시각 칸이 없어서 담은 시각 기준으로 지우기만 한다(12/04 결정). 화면은 볼 때마다 C에서 새로 받는다.
 * 실패하면 그대로 남아 다음 날 다시 시도된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SavedPlaceLocationScheduler {

    private final SavedPlaceService savedPlaceService;

    // 매일 05:00 (한국 시간). B 공동 후보 구글 좌표 정리(04:45) 다음
    @Scheduled(cron = "0 0 5 * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
    public void clearDaily() {
        try {
            int cleared = savedPlaceService.clearOldGoogleLocations(DateTimeUtil.now());
            log.info("보관함 30일 지난 구글 위경도 정리: {}개", cleared);
        } catch (RuntimeException e) {
            log.warn("보관함 구글 위경도를 정리하지 못했습니다. reason={}", e.getClass().getSimpleName());
        }
    }
}
