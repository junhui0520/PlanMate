package com.planmate.notification.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.notification.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.lang.reflect.Method;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** SUP-03-02 알림 30일 보관 정리 작업: 하루 1번 04:30, 지금 - 30일 이하로 만든 알림을 지운다 */
class NotificationSchedulerTest {

    @Test
    void 지금에서_30일_전_기준으로_지난_알림을_지운다() {
        NotificationRepository repository = mock(NotificationRepository.class);
        given(repository.deleteByCreatedAtLessThanEqual(any(LocalDateTime.class))).willReturn(3);
        LocalDateTime before = DateTimeUtil.now();

        new NotificationScheduler(repository).deleteExpiredDaily();

        verify(repository).deleteByCreatedAtLessThanEqual(argThat(cutoff ->
                !cutoff.isBefore(before.minusDays(30)) && !cutoff.isAfter(DateTimeUtil.now().minusDays(30))));
    }

    @Test
    void 삭제가_실패해도_예외를_밖으로_던지지_않는다() {
        NotificationRepository repository = mock(NotificationRepository.class);
        given(repository.deleteByCreatedAtLessThanEqual(any(LocalDateTime.class)))
                .willThrow(new IllegalStateException("db"));

        assertThatCode(() -> new NotificationScheduler(repository).deleteExpiredDaily()).doesNotThrowAnyException();
    }

    @Test
    void 매일_04시_30분_한국_시간에_돈다() throws NoSuchMethodException {
        Method method = NotificationScheduler.class.getMethod("deleteExpiredDaily");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);

        assertThat(scheduled.zone()).isEqualTo(DateTimeUtil.SCHEDULER_ZONE);
        CronExpression cron = CronExpression.parse(scheduled.cron());
        LocalDateTime first = cron.next(LocalDateTime.of(2026, 12, 1, 10, 0));
        LocalDateTime second = cron.next(first);
        assertThat(first).isEqualTo(LocalDateTime.of(2026, 12, 2, 4, 30));
        assertThat(second).isEqualTo(LocalDateTime.of(2026, 12, 3, 4, 30));
    }
}
