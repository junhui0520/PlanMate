package com.planmate.member.service;

import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.repository.WithdrawalJobRepository;
import com.planmate.trip.service.TrashService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 탈퇴 후 2주 안 재가입 복원 (A-U02, ACC-06). 같은 이메일(이메일 가입) 또는 같은 소셜 계정(소셜 최초 가입)으로 다시 가입하면
 * 새 회원을 만들지 않고 탈퇴 전 회원과 여행을 되살린다. 가입 처리(SignupService·OAuthService)가 회원 행을 잠근 트랜잭션 안에서만 부른다.
 * 되살리는 것: 회원(ACTIVE, 닉네임·집 주소·비밀번호는 가입 화면의 새 값), 탈퇴로 지운 소유 여행(B, 참여자는 다시 초대받아야 함),
 * 남아 있던 다른 사람 여행 참여·댓글·프로필 사진·이용 제한(탈퇴 처리 중 숨김이 회원 상태만 보므로 자동으로 다시 보임).
 * 되살리지 않는 것: 탈퇴 때 지운 좋아요·북마크·보관함·받은 알림·개인 출발 정보, 비공개로 바꾼 공개 게시물(12/1 결정).
 */
@Service
@RequiredArgsConstructor
public class RejoinService {

    private final TrashService trashService; // 탈퇴로 지운 소유 여행 복원·원래 휴지통 여행 보관 기간 이어 가기 (B)
    private final WithdrawalJobRepository withdrawalJobRepository; // ACC-06-04 연결 해제 대기 멈추기 (A)

    /**
     * 잠근 탈퇴 회원을 복원한다(없으면 오류). 2주 안인지는 부르는 쪽이 Member.isRejoinable로 먼저 확인한다.
     * passwordHash: 이메일 회원은 새 비밀번호 해시, 소셜 회원은 null.
     * 순서: 회원 복원 → 탈퇴로 지운 소유 여행 복원 → 탈퇴 전부터 휴지통에 있던 여행의 삭제 시각을 탈퇴 기간만큼 미룸(옛 탈퇴 시각 기준).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(Member member, String nickname, HomeAddressRequest home, String passwordHash, LocalDateTime now) {
        LocalDateTime withdrawnAt = member.getDeletedAt(); // 복원하면 비워지므로 먼저 둔다
        member.restore(nickname, home.zipCode(), home.address(), home.addressDetail(), passwordHash, now);
        trashService.restoreForWithdrawal(member.getMemberId());
        trashService.resumeTrashAfterRejoin(member.getMemberId(), withdrawnAt);
        // ACC-06-04 아직 끝나지 않은 소셜 연결 해제(PENDING·FAILED)는 더 하지 않는다 → NOT_NEEDED, DONE은 그대로
        withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(member.getMemberId())
                .ifPresent(WithdrawalJob::cancelUnlinkForRejoin);
    }
}
