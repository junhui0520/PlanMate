package com.planmate.route.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.route.service.RouteService;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.lang.reflect.Method;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** RTE-02-01 구간 경로 캐시 정리 작업: 한 시간마다, 지금 시각 기준으로 만료된 구간을 지운다 */
class RouteSegmentCleanupSchedulerTest {

    @Test
    void 지금_시각_기준으로_만료된_구간을_지운다() {
        RouteService routeService = mock(RouteService.class);
        given(routeService.deleteExpiredSegments(any(LocalDateTime.class))).willReturn(3);
        LocalDateTime before = DateTimeUtil.now();

        new RouteSegmentCleanupScheduler(routeService).deleteExpiredHourly();

        verify(routeService).deleteExpiredSegments(argThat(
                now -> !now.isBefore(before) && !now.isAfter(DateTimeUtil.now())));
    }

    @Test
    void 한_시간마다_한국_시간으로_돈다() throws NoSuchMethodException {
        Method method = RouteSegmentCleanupScheduler.class.getMethod("deleteExpiredHourly");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);

        assertThat(scheduled.zone()).isEqualTo(DateTimeUtil.SCHEDULER_ZONE);
        CronExpression cron = CronExpression.parse(scheduled.cron());
        LocalDateTime first = cron.next(LocalDateTime.of(2026, 12, 1, 10, 0));
        LocalDateTime second = cron.next(first);
        assertThat(first).isEqualTo(LocalDateTime.of(2026, 12, 1, 10, 20));
        assertThat(second).isEqualTo(LocalDateTime.of(2026, 12, 1, 11, 20));
    }
}
