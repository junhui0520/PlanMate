package com.planmate.member.service;

import com.planmate.auth.client.OAuthClient;
import com.planmate.auth.client.OAuthClient.UnlinkResult;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.entity.WithdrawalJob.UnlinkStatus;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.repository.WithdrawalJobRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ACC-06-04 소셜 연결 해제·재처리 (DB·외부 호출 없이) */
@ExtendWith(MockitoExtension.class)
class SocialUnlinkServiceTest {

    private static final Long ME = 7L;
    private static final Long JOB = 30L;

    @Mock private OAuthClient oauthClient;
    @Mock private MemberRepository memberRepository;
    @Mock private WithdrawalJobRepository withdrawalJobRepository;

    @InjectMocks
    private SocialUnlinkService socialUnlinkService;

    @Test
    void 이메일_회원은_부르지도_기록하지도_않고_NOT_NEEDED() {
        assertThat(socialUnlinkService.unlinkAfterWithdrawal(ME, Provider.EMAIL, null)).isEqualTo(UnlinkStatus.NOT_NEEDED);
        verifyNoInteractions(oauthClient, withdrawalJobRepository);
    }

    @Test
    void 카카오는_회원의_제공자_회원_ID로_해제하고_최근_작업에_DONE을_기록한다() {
        given(memberRepository.findById(ME)).willReturn(Optional.of(kakaoMember()));
        given(oauthClient.unlink(Provider.KAKAO, "12345", null)).willReturn(UnlinkResult.done());
        given(withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(ME)).willReturn(Optional.of(job()));

        assertThat(socialUnlinkService.unlinkAfterWithdrawal(ME, Provider.KAKAO, null)).isEqualTo(UnlinkStatus.DONE);
        verify(withdrawalJobRepository).updateUnlink(JOB, UnlinkStatus.DONE, null);
    }

    @Test
    void 키가_없으면_PENDING과_UNLINK_NOT_CONFIGURED를_기록한다() {
        given(memberRepository.findById(ME)).willReturn(Optional.of(kakaoMember()));
        given(oauthClient.unlink(Provider.KAKAO, "12345", null)).willReturn(UnlinkResult.pending("UNLINK_NOT_CONFIGURED"));
        given(withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(ME)).willReturn(Optional.of(job()));

        assertThat(socialUnlinkService.unlinkAfterWithdrawal(ME, Provider.KAKAO, null)).isEqualTo(UnlinkStatus.PENDING);
        verify(withdrawalJobRepository).updateUnlink(JOB, UnlinkStatus.PENDING, "UNLINK_NOT_CONFIGURED");
    }

    @Test
    void 네이버는_넘겨받은_토큰으로_해제하고_실패면_FAILED와_코드를_기록한다() {
        given(oauthClient.unlink(Provider.NAVER, null, "naver-token")).willReturn(UnlinkResult.failed("UNLINK_REJECTED_401"));
        given(withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(ME)).willReturn(Optional.of(job()));

        assertThat(socialUnlinkService.unlinkAfterWithdrawal(ME, Provider.NAVER, "naver-token")).isEqualTo(UnlinkStatus.FAILED);
        verify(withdrawalJobRepository).updateUnlink(JOB, UnlinkStatus.FAILED, "UNLINK_REJECTED_401");
        verify(memberRepository, never()).findById(any()); // 네이버·구글은 제공자 회원 ID가 필요 없음
    }

    @Test
    void 해제_호출이_예상_못한_예외를_던져도_FAILED_UNLINK_PROVIDER_ERROR로_끝난다() {
        given(oauthClient.unlink(Provider.GOOGLE, null, "t")).willThrow(new IllegalStateException("boom"));
        given(withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(ME)).willReturn(Optional.of(job()));

        assertThat(socialUnlinkService.unlinkAfterWithdrawal(ME, Provider.GOOGLE, "t")).isEqualTo(UnlinkStatus.FAILED);
        verify(withdrawalJobRepository).updateUnlink(JOB, UnlinkStatus.FAILED, "UNLINK_PROVIDER_ERROR");
    }

    @Test
    void 결과_기록이_실패해도_예외를_올리지_않고_해제_결과를_돌려준다() {
        given(oauthClient.unlink(Provider.GOOGLE, null, "t")).willReturn(UnlinkResult.done());
        given(withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(ME)).willReturn(Optional.of(job()));
        given(withdrawalJobRepository.updateUnlink(anyLong(), any(), any())).willThrow(new IllegalStateException("db"));

        assertThat(socialUnlinkService.unlinkAfterWithdrawal(ME, Provider.GOOGLE, "t")).isEqualTo(UnlinkStatus.DONE);
    }

    @Test
    void 재처리는_PENDING_FAILED_탈퇴_처리_중_카카오_회원만_다시_요청한다() {
        WithdrawalJob first = job();
        WithdrawalJob second = job();
        ReflectionTestUtils.setField(second, "jobId", 31L);
        ReflectionTestUtils.setField(second, "memberId", 8L);
        given(withdrawalJobRepository.findUnlinkRetryTargets(List.of(UnlinkStatus.PENDING, UnlinkStatus.FAILED),
                Member.Status.WITHDRAWN, Provider.KAKAO)).willReturn(List.of(first, second));
        given(memberRepository.findById(ME)).willReturn(Optional.of(kakaoMember()));
        given(memberRepository.findById(8L)).willReturn(Optional.empty());
        given(oauthClient.unlink(Provider.KAKAO, "12345", null)).willReturn(UnlinkResult.done());
        given(oauthClient.unlink(Provider.KAKAO, null, null)).willReturn(UnlinkResult.failed("UNLINK_PROVIDER_ERROR"));

        assertThat(socialUnlinkService.retryPending()).isEqualTo(1);
        verify(withdrawalJobRepository).updateUnlink(JOB, UnlinkStatus.DONE, null);
        verify(withdrawalJobRepository).updateUnlink(31L, UnlinkStatus.FAILED, "UNLINK_PROVIDER_ERROR");
        verify(oauthClient, never()).unlink(eq(Provider.NAVER), any(), any());
        verify(oauthClient, never()).unlink(eq(Provider.GOOGLE), any(), any());
    }

    @Test
    void 결과_기록은_부르는_쪽_트랜잭션과_따로_REQUIRES_NEW() throws NoSuchMethodException {
        Transactional tx = WithdrawalJobRepository.class.getMethod("updateUnlink", Long.class, UnlinkStatus.class, String.class)
                .getAnnotation(Transactional.class);
        assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(SocialUnlinkService.class.getAnnotation(Transactional.class)).isNull(); // 외부 호출을 트랜잭션 안에서 하지 않음
    }

    private static Member kakaoMember() {
        Member member = Member.createSocialMember(Provider.KAKAO, "12345", "카카오회원");
        ReflectionTestUtils.setField(member, "memberId", ME);
        return member;
    }

    private static WithdrawalJob job() {
        WithdrawalJob job = WithdrawalJob.completed(ME, true, LocalDateTime.of(2026, 12, 7, 9, 0));
        ReflectionTestUtils.setField(job, "jobId", JOB);
        return job;
    }
}
