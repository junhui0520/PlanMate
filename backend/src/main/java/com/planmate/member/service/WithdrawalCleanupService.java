package com.planmate.member.service;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.service.PostCommentService;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.repository.WithdrawalJobRepository;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantLeaveService;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.service.TrashService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 탈퇴 2주 뒤 회원 정리 (ACC-06-03, A-U02). 탈퇴 처리 중(WITHDRAWN) 회원이 탈퇴 시각 + 14일이 지나면 회원 행까지 지운다.
 * 부르는 곳: WithdrawalScheduler(매일 05:30, 회원마다 새 트랜잭션) / 같은 이메일·소셜 계정으로 다시 가입할 때(가입 트랜잭션 안).
 * 정리 순서(한 트랜잭션, 하나라도 실패하면 회원 한 명 전체를 되돌려 다음 실행 때 다시 시도):
 * 1) 회원 행 잠금·재확인 (그사이 재가입 복원됐거나 이미 지워졌으면 건너뜀)
 * 2) 다른 사람 여행 참여마다 개인 체크리스트·개인 경비(D)·개인 출발 정보(C) → 참여 행 (A ParticipantLeaveService)
 *    소유자 행은 남긴다: B가 소유 여행을 이 행으로 찾는다
 * 3) 소유 휴지통 여행 영구 삭제(B TrashService.purgeForWithdrawal, 탈퇴로 지운 여행 + 원래 휴지통 여행, 여행 안 개인 경비도 함께)
 * 4) 이 회원 댓글 삭제(D PostCommentService.deleteAllByMember), 아직 PENDING인 소셜 연결 해제는 FAILED로(ACC-06-04)
 * 5) 회원 행 삭제 → 바로 flush (같은 트랜잭션에서 같은 이메일·소셜 ID로 새 회원을 넣을 때 UQ_MEMBER_01·02에 걸리지 않게)
 * 나머지는 DB가 정리한다: 알림·이용 제한·프로필 사진·참여 행 등 CASCADE, 문의·신고·게시물 작성자 등 SET NULL(화면은 "탈퇴한 회원").
 * 잠금 순서: 회원 행 → 개인 자료·참여 행 → 여행 행 → 댓글 행. 탈퇴 확정(회원 → 여행 → 요청 → D)과 같은 방향이다.
 */
@Service
@RequiredArgsConstructor
public class WithdrawalCleanupService {

    private final MemberRepository memberRepository;
    private final ParticipantService participantService; // 내 여행·역할 (A)
    private final ParticipantLeaveService participantLeaveService; // 다른 사람 여행 참여 끊기 (A)
    private final TrashService trashService; // 소유 휴지통 여행 영구 삭제 (B)
    private final PostCommentService postCommentService; // 댓글 삭제 (D)
    private final WithdrawalJobRepository withdrawalJobRepository; // ACC-06-04 연결 해제 대기 → FAILED (A)

    /** 정리할 회원 ID: 탈퇴 처리 중이고 탈퇴 시각 <= now - 14일, 오래된 순 (WithdrawalScheduler) */
    @Transactional(readOnly = true)
    public List<Long> findExpiredMemberIds(LocalDateTime now) {
        return memberRepository.findIdsWithdrawnBefore(Member.Status.WITHDRAWN, now.minusDays(Member.REJOIN_DAYS));
    }

    /**
     * 정리 작업용: 회원 한 명을 새 트랜잭션에서 정리한다(실패해도 다른 회원 정리에 영향 없음).
     * 잠근 뒤 다시 보아 아직 2주 지난 탈퇴 회원일 때만 지운다. 지웠으면 true, 건너뛰었으면 false.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean purgeExpired(Long memberId) {
        Member member = memberRepository.findByIdForUpdate(memberId).orElse(null);
        if (member == null || !member.isExpiredWithdrawn(DateTimeUtil.now())) {
            return false; // 그사이 복원됐거나 이미 지워짐
        }
        purge(member);
        return true;
    }

    /**
     * 다시 가입할 때: 이미 잠근 2주 지난 탈퇴 회원을 가입 트랜잭션 안에서 정리한다(없으면 오류).
     * 정리한 뒤 부르는 쪽이 같은 이메일·소셜 ID로 새 회원을 만든다. 2주가 지나지 않았으면 부르는 쪽 실수라 IllegalStateException.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void purgeWithinSignup(Member member) {
        if (!member.isExpiredWithdrawn(DateTimeUtil.now())) {
            throw new IllegalStateException("2주가 지난 탈퇴 회원만 정리할 수 있다");
        }
        purge(member);
    }

    private void purge(Member member) {
        Long memberId = member.getMemberId();
        participantService.findMyTripRoles(memberId).entrySet().stream() // 2) 다른 사람 여행 참여
                .filter(entry -> entry.getValue() != TripMember.Role.OWNER)
                .map(Map.Entry::getKey)
                .sorted()
                .forEach(tripId -> participantLeaveService.endParticipationForWithdrawalCleanup(tripId, memberId));
        trashService.purgeForWithdrawal(memberId); // 3) 소유 휴지통 여행
        postCommentService.deleteAllByMember(memberId); // 4) 댓글
        // ACC-06-04 아직 PENDING인 소셜 연결 해제는 FAILED로 (회원 행을 지우면 MEMBER_ID는 DB가 비움)
        withdrawalJobRepository.failPendingUnlinkOf(memberId, WithdrawalJob.UnlinkStatus.PENDING, WithdrawalJob.UnlinkStatus.FAILED);
        memberRepository.delete(member); // 5) 회원 행
        memberRepository.flush();
    }
}
