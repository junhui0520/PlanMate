package com.planmate.schedule.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.schedule.service.CandidateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * V05 공동 후보의 구글 좌표를 받은 지 30일이 지나면 하루 1번 정리한다.
 * 다시 받으면 새 좌표로 바꾸고, 받지 못하면 좌표를 비운다(화면에 보일 때 다시 받음).
 * 실패하면 정리하지 못한 후보가 그대로 남아 다음 날 다시 시도된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GoogleLocationScheduler {

    private final CandidateService candidateService;

    // 매일 04:45 (한국 시간). 휴지통 영구 삭제(04:00) 뒤라 지워질 여행의 후보는 부르지 않는다
    @Scheduled(cron = "0 45 4 * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
    public void cleanUpDaily() {
        try {
            int changed = candidateService.cleanUpOldGoogleLocations(DateTimeUtil.now());
            log.info("30일 지난 구글 좌표 정리: {}개", changed);
        } catch (RuntimeException e) {
            log.warn("30일 지난 구글 좌표를 정리하지 못했습니다. reason={}", e.getClass().getSimpleName());
        }
    }
}
