package com.planmate.notification.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * SUP-03-02 알림 보관 기간(만든 시각 기준 30일)이 지난 알림을 하루 1번 삭제한다. 읽음 여부와 상관없다.
 * 실패해도 다음 날 다시 지우므로 운영 로그만 남긴다.
 * 삭제는 저장소 호출 하나(자체 트랜잭션)라 여기에 @Transactional을 두지 않는다:
 * 두면 커밋 실패가 이 메서드 밖에서 나서 잡을 수 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationScheduler {

    private final NotificationRepository notificationRepository;

    // 매일 04:30 (한국 시간). TrashPurgeScheduler(04:00, 영구 삭제 때 알림도 지움)와 겹치지 않게
    @Scheduled(cron = "0 30 4 * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
    public void deleteExpiredDaily() {
        try {
            int deleted = notificationRepository.deleteByCreatedAtLessThanEqual(
                    DateTimeUtil.now().minusDays(Notification.RETENTION_DAYS));
            log.info("30일 지난 알림 삭제: {}개", deleted);
        } catch (RuntimeException e) {
            log.warn("30일 지난 알림을 삭제하지 못했습니다. reason={}", e.getClass().getSimpleName());
        }
    }
}
