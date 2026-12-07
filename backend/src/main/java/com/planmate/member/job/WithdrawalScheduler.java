package com.planmate.member.job;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.service.SocialUnlinkService;
import com.planmate.member.service.WithdrawalCleanupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * ACC-06-03 탈퇴 2주 뒤 회원 정리를 하루 1번 한다 (A-U02). 회원마다 따로 저장해서 한 명이 실패해도 다음 회원은 정리된다.
 * 실패한 회원은 WITHDRAWN 그대로 남아 다음 실행 때 다시 시도된다. 로그에는 회원 ID와 예외 종류만 남긴다.
 * 재가입 복원 가능 여부는 이 작업 시각이 아니라 탈퇴 시각 + 14일 기준이라(가입 때 바로 판정·정리) 실행 시각은 결과에 영향이 없다.
 * 회원 정리 전에 소셜 연결 해제 재처리(ACC-06-04)를 먼저 한다: PENDING·FAILED + 회원 WITHDRAWN + 카카오만(네이버·구글은 토큰이 없어 그대로).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WithdrawalScheduler {

    private final WithdrawalCleanupService withdrawalCleanupService;
    private final SocialUnlinkService socialUnlinkService; // ACC-06-04 카카오 연결 해제 재처리

    // 매일 05:30 (한국 시간). 04:00 휴지통·04:30 알림·04:45·05:00 위치 작업과 겹치지 않게
    @Scheduled(cron = "0 30 5 * * *", zone = DateTimeUtil.SCHEDULER_ZONE)
    public void cleanupDaily() {
        cleanup(DateTimeUtil.now());
    }

    /** 정리 대상을 찾아 한 명씩 정리한다. 정리한 회원 수를 돌려준다 (시험에서 바로 부르려고 package-private) */
    int cleanup(LocalDateTime now) {
        retryUnlink(); // ACC-06-04 회원 정리 전에 카카오 연결 해제 재처리 (정리될 회원도 한 번 더 시도)
        List<Long> memberIds = withdrawalCleanupService.findExpiredMemberIds(now);
        int purged = 0;
        int failed = 0;
        for (Long memberId : memberIds) {
            try {
                if (withdrawalCleanupService.purgeExpired(memberId)) {
                    purged++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("탈퇴 회원 정리 실패 memberId={} reason={}", memberId, e.getClass().getSimpleName());
            }
        }
        log.info("탈퇴 2주 지난 회원 정리: 성공 {}명, 실패 {}명", purged, failed);
        return purged;
    }

    // 재처리가 실패해도 회원 정리는 그대로 한다
    private void retryUnlink() {
        try {
            socialUnlinkService.retryPending();
        } catch (RuntimeException e) {
            log.warn("소셜 연결 해제 재처리 실패 reason={}", e.getClass().getSimpleName());
        }
    }
}
