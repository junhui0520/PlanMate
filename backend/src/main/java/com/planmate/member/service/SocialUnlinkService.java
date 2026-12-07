package com.planmate.member.service;

import com.planmate.auth.client.OAuthClient;
import com.planmate.auth.client.OAuthClient.UnlinkResult;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.entity.WithdrawalJob.UnlinkStatus;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.repository.WithdrawalJobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * ACC-06-04 소셜 연결 해제·실패 재처리. 이 클래스에는 @Transactional이 없다: 외부 호출(최대 3초)을 DB 트랜잭션 안에서 하지 않고,
 * 결과는 WithdrawalJobRepository.updateUnlink가 따로(REQUIRES_NEW) 저장한다.
 * - 탈퇴 커밋 뒤 1번: 카카오는 어드민 키, 네이버·구글은 탈퇴 확인 콜백 요청 메모리의 접근 토큰. 이메일 회원은 NOT_NEEDED(호출 없음)
 * - 실패해도 탈퇴는 이미 끝났다. 상태: DONE / FAILED(+오류 코드) / 키 없음이면 PENDING + UNLINK_NOT_CONFIGURED
 * - 재처리(WithdrawalScheduler 매일 05:30, 회원 정리 전): PENDING·FAILED + 회원 WITHDRAWN + 카카오만. 네이버·구글은 토큰이 없어 그대로
 * 토큰·제공자 회원 ID·외부 응답 원문은 로그에 남기지 않는다(회원 ID·제공자·오류 코드만).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialUnlinkService {

    private static final List<UnlinkStatus> RETRY_STATUSES = List.of(UnlinkStatus.PENDING, UnlinkStatus.FAILED);

    private final OAuthClient oauthClient;
    private final MemberRepository memberRepository;
    private final WithdrawalJobRepository withdrawalJobRepository;

    /**
     * 탈퇴가 커밋된 뒤 1번 부른다(컨트롤러가 세션을 끝낸 다음). 결과 상태를 돌려준다.
     * accessToken: 네이버·구글 탈퇴 확인 때 받은 접근 토큰(그 밖에는 null). 이 메서드 안에서만 쓰고 버린다.
     */
    public UnlinkStatus unlinkAfterWithdrawal(Long memberId, Provider provider, String accessToken) {
        if (provider == null || provider == Provider.EMAIL) {
            return UnlinkStatus.NOT_NEEDED;
        }
        String providerUserId = provider == Provider.KAKAO
                ? memberRepository.findById(memberId).map(Member::getProviderUserId).orElse(null)
                : null;
        UnlinkResult result = callSafely(provider, providerUserId, accessToken);
        withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(memberId)
                .ifPresent(job -> record(job.getJobId(), memberId, result));
        return toStatus(result);
    }

    /**
     * 재처리 (WithdrawalScheduler, 회원 정리 전). 카카오 회원의 PENDING·FAILED 작업만 다시 요청한다.
     * 재시도 횟수·다음 시각은 기록하지 않는다(11/23 결정). 해제된 건수를 돌려준다.
     */
    public int retryPending() {
        List<WithdrawalJob> targets = withdrawalJobRepository.findUnlinkRetryTargets(
                RETRY_STATUSES, Member.Status.WITHDRAWN, Provider.KAKAO);
        int done = 0;
        for (WithdrawalJob job : targets) {
            String providerUserId = memberRepository.findById(job.getMemberId())
                    .map(Member::getProviderUserId).orElse(null);
            UnlinkResult result = callSafely(Provider.KAKAO, providerUserId, null);
            record(job.getJobId(), job.getMemberId(), result);
            if (toStatus(result) == UnlinkStatus.DONE) {
                done++;
            }
        }
        if (!targets.isEmpty()) {
            log.info("소셜 연결 해제 재처리: 대상 {}건, 해제 {}건", targets.size(), done);
        }
        return done;
    }

    // 외부 호출에서 예상하지 못한 예외가 나도 탈퇴·재처리를 멈추지 않는다
    private UnlinkResult callSafely(Provider provider, String providerUserId, String accessToken) {
        try {
            return oauthClient.unlink(provider, providerUserId, accessToken);
        } catch (RuntimeException e) {
            log.warn("소셜 연결 해제 호출 실패: provider={}, reason={}", provider, e.getClass().getSimpleName());
            return UnlinkResult.failed(OAuthClient.UNLINK_PROVIDER_ERROR);
        }
    }

    // 기록이 실패해도 탈퇴는 그대로. 다음 재처리 때 다시 시도된다
    private void record(Long jobId, Long memberId, UnlinkResult result) {
        try {
            withdrawalJobRepository.updateUnlink(jobId, toStatus(result), result.errorCode());
        } catch (RuntimeException e) {
            log.warn("소셜 연결 해제 결과 기록 실패: memberId={}, reason={}", memberId, e.getClass().getSimpleName());
        }
    }

    private static UnlinkStatus toStatus(UnlinkResult result) {
        return switch (result.outcome()) {
            case DONE -> UnlinkStatus.DONE;
            case PENDING -> UnlinkStatus.PENDING;
            case FAILED -> UnlinkStatus.FAILED;
        };
    }
}
