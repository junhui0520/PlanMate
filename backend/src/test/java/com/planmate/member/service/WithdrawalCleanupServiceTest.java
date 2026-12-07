package com.planmate.member.service;

import com.planmate.community.service.PostCommentService;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.repository.WithdrawalJobRepository;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantLeaveService;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.service.TrashService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ACC-06-03 탈퇴 2주 뒤 회원 정리 (DB 없이) */
@ExtendWith(MockitoExtension.class)
class WithdrawalCleanupServiceTest {

    private static final Long ME = 7L;
    private static final Long MY_TRIP = 10L; // 내가 소유한(탈퇴로 지운) 여행
    private static final Long OTHERS_TRIP_A = 20L; // 다른 사람 여행 (편집 참여)
    private static final Long OTHERS_TRIP_B = 30L; // 다른 사람 여행 (조회 참여)

    @Mock private MemberRepository memberRepository;
    @Mock private ParticipantService participantService;
    @Mock private ParticipantLeaveService participantLeaveService;
    @Mock private TrashService trashService;
    @Mock private PostCommentService postCommentService;
    @Mock private WithdrawalJobRepository withdrawalJobRepository;

    @InjectMocks
    private WithdrawalCleanupService withdrawalCleanupService;

    @Test
    void 정리는_회원_잠금_다른_사람_여행_참여_끊기_소유_여행_영구_삭제_댓글_회원_행_순서() {
        Member member = withdrawn(LocalDateTime.now().minusDays(15));
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member));
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of(
                MY_TRIP, TripMember.Role.OWNER, OTHERS_TRIP_B, TripMember.Role.VIEWER, OTHERS_TRIP_A, TripMember.Role.EDITOR));

        assertThat(withdrawalCleanupService.purgeExpired(ME)).isTrue();

        InOrder order = inOrder(memberRepository, participantLeaveService, trashService, postCommentService,
                withdrawalJobRepository);
        order.verify(memberRepository).findByIdForUpdate(ME);
        order.verify(participantLeaveService).endParticipationForWithdrawalCleanup(OTHERS_TRIP_A, ME); // 여행 ID 순
        order.verify(participantLeaveService).endParticipationForWithdrawalCleanup(OTHERS_TRIP_B, ME);
        order.verify(trashService).purgeForWithdrawal(ME);
        order.verify(postCommentService).deleteAllByMember(ME);
        order.verify(withdrawalJobRepository).failPendingUnlinkOf(ME, WithdrawalJob.UnlinkStatus.PENDING,
                WithdrawalJob.UnlinkStatus.FAILED); // ACC-06-04 아직 PENDING이면 FAILED로 (회원 행 삭제 직전)
        order.verify(memberRepository).delete(member);
        order.verify(memberRepository).flush(); // 같은 이메일·소셜 ID 새 회원보다 먼저 반영
        // 소유 여행의 소유자 행은 끊지 않는다(B가 이 행으로 소유 여행을 찾음)
        verify(participantLeaveService, never()).endParticipationForWithdrawalCleanup(eq(MY_TRIP), anyLong());
    }

    @Test
    void 잠근_뒤_2주가_안_지났거나_복원됐거나_없으면_건너뛴다() {
        given(memberRepository.findByIdForUpdate(ME))
                .willReturn(Optional.of(withdrawn(LocalDateTime.now().minusHours(336).plusMinutes(1)))) // 336시간 직전
                .willReturn(Optional.of(active())) // 그사이 재가입 복원
                .willReturn(Optional.empty()); // 그사이 가입 중 정리로 지워짐

        assertThat(withdrawalCleanupService.purgeExpired(ME)).isFalse();
        assertThat(withdrawalCleanupService.purgeExpired(ME)).isFalse();
        assertThat(withdrawalCleanupService.purgeExpired(ME)).isFalse();
        verifyNoInteractions(participantService, participantLeaveService, trashService, postCommentService);
        verify(memberRepository, never()).delete(any());
    }

    @Test
    void 탈퇴_336시간이_되면_정리한다() {
        Member member = withdrawn(LocalDateTime.now().minusHours(336));
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member));
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of());

        assertThat(withdrawalCleanupService.purgeExpired(ME)).isTrue();
        verify(memberRepository).delete(member);
    }

    @Test
    void 가입_중_정리는_잠근_회원을_같은_순서로_지운다() {
        Member member = withdrawn(LocalDateTime.now().minusDays(20));
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of(OTHERS_TRIP_A, TripMember.Role.EDITOR));

        withdrawalCleanupService.purgeWithinSignup(member);

        InOrder order = inOrder(participantLeaveService, trashService, postCommentService, memberRepository);
        order.verify(participantLeaveService).endParticipationForWithdrawalCleanup(OTHERS_TRIP_A, ME);
        order.verify(trashService).purgeForWithdrawal(ME);
        order.verify(postCommentService).deleteAllByMember(ME);
        order.verify(memberRepository).delete(member);
        order.verify(memberRepository).flush();
        verify(memberRepository, never()).findByIdForUpdate(any()); // 가입 쪽이 이미 잠금
    }

    @Test
    void 가입_중_정리에_2주가_안_지난_회원이_오면_아무것도_지우지_않고_예외() {
        Member member = withdrawn(LocalDateTime.now().minusDays(13));

        assertThatThrownBy(() -> withdrawalCleanupService.purgeWithinSignup(member)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(participantService, trashService, postCommentService);
        verify(memberRepository, never()).delete(any());
    }

    @Test
    void 중간에_실패하면_예외가_그대로_나가고_회원_행은_지우지_않는다() {
        Member member = withdrawn(LocalDateTime.now().minusDays(15));
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member));
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of());
        given(trashService.purgeForWithdrawal(ME)).willThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> withdrawalCleanupService.purgeExpired(ME)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(postCommentService);
        verify(memberRepository, never()).delete(any());
    }

    @Test
    void 정리_대상은_탈퇴_시각_now_빼기_14일_이하() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 5, 30);
        given(memberRepository.findIdsWithdrawnBefore(Member.Status.WITHDRAWN, now.minusDays(14))).willReturn(List.of(3L, 5L));

        assertThat(withdrawalCleanupService.findExpiredMemberIds(now)).containsExactly(3L, 5L);
    }

    @Test
    void 트랜잭션_조건() throws NoSuchMethodException {
        assertThat(tx("purgeExpired", Long.class).propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(tx("purgeWithinSignup", Member.class).propagation()).isEqualTo(Propagation.MANDATORY);
        assertThat(tx("findExpiredMemberIds", LocalDateTime.class).readOnly()).isTrue();
    }

    private static Transactional tx(String name, Class<?>... types) throws NoSuchMethodException {
        return WithdrawalCleanupService.class.getMethod(name, types).getAnnotation(Transactional.class);
    }

    private static Member active() {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", ME);
        return member;
    }

    private static Member withdrawn(LocalDateTime deletedAt) {
        Member member = active();
        member.withdraw(deletedAt);
        return member;
    }
}
