package com.planmate.route.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.route.service.RouteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * RTE-02-01 구간 경로 캐시 정리. 유효 기간(24시간, EXPIRES_AT)이 지난 ROUTE_SEGMENT 행을 지운다.
 * 만료된 행은 이미 다시 쓰지 않지만(화면을 열면 다시 조회), 구글 경로 결과를 기간보다 오래 두지 않으려고 지운다.
 * 한 시간마다 돌아서 만료 뒤 길어야 1시간 안에 지워진다. 실패해도 다음 실행 때 다시 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RouteSegmentCleanupScheduler {

    private final RouteService routeService;

    // 매시 20분 (한국 시간). 다른 정해진 작업(04:00 휴지통, 11:05 환율)과 겹치지 않게
    @Scheduled(cron = "0 20 * * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
    public void deleteExpiredHourly() {
        int deleted = routeService.deleteExpiredSegments(DateTimeUtil.now());
        if (deleted > 0) {
            log.info("만료된 구간 경로 {}개 삭제", deleted);
        }
    }
}
