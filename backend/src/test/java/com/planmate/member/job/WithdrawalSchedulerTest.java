package com.planmate.member.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.service.SocialUnlinkService;
import com.planmate.member.service.WithdrawalCleanupService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;

/** ACC-06-03 탈퇴 2주 뒤 정리 작업 (시각을 바꾸지 않고 정리 부분을 바로 부름) */
@ExtendWith(MockitoExtension.class)
class WithdrawalSchedulerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 20, 5, 30);

    @Mock
    private WithdrawalCleanupService withdrawalCleanupService;

    @Mock
    private SocialUnlinkService socialUnlinkService;

    @InjectMocks
    private WithdrawalScheduler scheduler;

    @Test
    void 대상_회원을_한_명씩_정리하고_한_명이_실패해도_다음_회원을_계속한다() {
        given(withdrawalCleanupService.findExpiredMemberIds(NOW)).willReturn(List.of(3L, 5L, 9L, 11L));
        given(withdrawalCleanupService.purgeExpired(3L)).willReturn(true);
        given(withdrawalCleanupService.purgeExpired(5L)).willThrow(new DataIntegrityViolationException("CK_BUDGET_ITEM_01"));
        given(withdrawalCleanupService.purgeExpired(9L)).willReturn(false); // 그사이 복원돼 건너뜀
        given(withdrawalCleanupService.purgeExpired(11L)).willReturn(true);

        int purged = scheduler.cleanup(NOW);

        assertThat(purged).isEqualTo(2);
        InOrder order = inOrder(socialUnlinkService, withdrawalCleanupService);
        order.verify(socialUnlinkService).retryPending(); // ACC-06-04 회원 정리 전에 카카오 재처리
        order.verify(withdrawalCleanupService).findExpiredMemberIds(NOW);
        order.verify(withdrawalCleanupService).purgeExpired(3L);
        order.verify(withdrawalCleanupService).purgeExpired(5L);
        order.verify(withdrawalCleanupService).purgeExpired(9L);
        order.verify(withdrawalCleanupService).purgeExpired(11L);
    }

    @Test
    void 대상이_없으면_0() {
        given(withdrawalCleanupService.findExpiredMemberIds(NOW)).willReturn(List.of());

        assertThat(scheduler.cleanup(NOW)).isZero();
        verify(withdrawalCleanupService).findExpiredMemberIds(NOW);
    }

    @Test
    void 매일_05시_30분_한국_시간() throws NoSuchMethodException {
        Scheduled scheduled = WithdrawalScheduler.class.getMethod("cleanupDaily").getAnnotation(Scheduled.class);
        assertThat(scheduled.cron()).isEqualTo("0 30 5 * * *");
        assertThat(scheduled.zone()).isEqualTo(DateTimeUtil.SCHEDULER_ZONE);
    }

    @Test
    void 연결_해제_재처리가_실패해도_회원_정리는_계속한다() {
        given(socialUnlinkService.retryPending()).willThrow(new IllegalStateException("boom"));
        given(withdrawalCleanupService.findExpiredMemberIds(NOW)).willReturn(List.of(3L));
        given(withdrawalCleanupService.purgeExpired(3L)).willReturn(true);

        assertThat(scheduler.cleanup(NOW)).isEqualTo(1);
    }
}
