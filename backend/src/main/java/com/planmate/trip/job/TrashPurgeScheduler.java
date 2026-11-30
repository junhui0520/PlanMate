package com.planmate.trip.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.trip.service.TrashService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * TRP-05-04 휴지통 보관 기간(7일)이 끝난 여행을 하루 1번 영구 삭제한다 (11/01 결정).
 * 실패한 여행은 PURGE_LOG에 남고 휴지통 상태 그대로라 다음 실행 때 다시 시도된다.
 * 복원 가능 여부는 이 작업 시각이 아니라 예정 시각(삭제 시각 + 7일) 기준이라 실행 시각은 결과에 영향이 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TrashPurgeScheduler {

    private final TrashService trashService;

    // 매일 04:00 (한국 시간). 기능정의서에는 '하루 1번'만 있어서 사용이 적은 새벽으로 둠
    @Scheduled(cron = "0 0 4 * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
    public void purgeDaily() {
        int purged = trashService.purgeExpired(DateTimeUtil.now());
        log.info("휴지통 보관 기간이 끝난 여행 {}개 영구 삭제", purged);
    }
}
