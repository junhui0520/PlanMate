package com.planmate.participant.service;

import com.planmate.budget.service.BudgetService;
import com.planmate.checklist.service.ChecklistService;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.entity.TripMember;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.repository.TripMemberRepository;
import com.planmate.route.service.PersonalTransferService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 참여 종료: COL-04-01 나가기, COL-04-02 내보내기, TRP-05-03 복원 때 빠지는 참여자의 개인 자료 삭제,
 * ACC-06-03 탈퇴 2주 뒤 정리의 참여 끊기.
 * ParticipantService와 나눈 이유: D의 ChecklistService·BudgetService가 ParticipantService를 주입받으므로,
 * ParticipantService가 D를 주입하면 순환 의존이 된다. A·B·C·D 서비스는 이 서비스를 직접 주입받지 않는다
 * (ParticipantService는 ObjectProvider로 늦게 꺼내 쓴다. 예외: A 탈퇴 정리 WithdrawalCleanupService는 가입·정리 작업에서만 불려 순환이 없어 직접 주입).
 *
 * 참여 종료 = 같은 트랜잭션에서 (A-U03, 11/23 결정)
 *   개인 체크리스트(D) + 개인 경비(D) + 개인 출발 정보(C) 삭제 → TRIP_MEMBER 행 삭제 → 열린 연결 종료(B, 커밋 뒤 전송).
 *   D·C 메서드는 권한·참여 여부를 보지 않아서 행 삭제 전에 부른다. 하나라도 실패하면 전부 되돌린다.
 *   다시 참여하면 새 행(조회)이고 지운 자료는 돌아오지 않는다. 일정·후보·메모·공통 경비·공동 체크리스트는 남는다.
 * 잠금 순서(교착 방지): 내보내기 = 소유자 행 → 대상 행 / 나가기 = 내 행만. (역할 변경도 소유자 행 → 대상 행)
 */
@Service
@RequiredArgsConstructor
public class ParticipantLeaveService {

    private final TripMemberRepository tripMemberRepository;
    // COL-05-03 무효 처리. OwnershipService는 D를 부르므로 주입받지 않고 A 테이블을 바로 쓴다
    private final OwnershipTransferRepository ownershipTransferRepository;
    private final MemberRepository memberRepository;
    private final TripAccessChecker tripAccessChecker;
    private final ChecklistService checklistService; // D: 개인 체크리스트 삭제
    private final BudgetService budgetService; // D: 개인 경비 삭제
    private final PersonalTransferService personalTransferService; // C: 개인 출발 정보 삭제
    private final SyncService syncService; // B: 열린 여행 화면 연결 종료
    private final NotificationService notificationService; // 내보내기 알림 (SUP-03)

    /**
     * COL-04-01 나가기 (편집·조회 참여자 본인). 소유자는 OWNER_CANNOT_LEAVE. 알림 없음.
     * 활성 여행의 참여자가 아니면(이미 나감·휴지통) RESOURCE_NOT_ACCESSIBLE.
     */
    @Transactional
    public void leave(Long tripId, Long memberId) {
        if (tripAccessChecker.requireParticipant(tripId, memberId) == TripMember.Role.OWNER) {
            throw new BusinessException(ErrorCode.OWNER_CANNOT_LEAVE);
        }
        TripMember me = tripMemberRepository.findByTripIdAndMemberIdForUpdate(tripId, memberId) // 내 행만 잠금
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (me.getRole() == TripMember.Role.OWNER) { // 잠그는 사이 소유권을 받았으면
            throw new BusinessException(ErrorCode.OWNER_CANNOT_LEAVE);
        }
        endParticipation(me);
    }

    /**
     * COL-04-02 내보내기 (현재 소유자만, 시스템 관리자라도 소유자가 아니면 불가).
     * - 소유자가 아니면 KICK_OWNER_ONLY, 소유자 자신이면 OWNER_CANNOT_LEAVE
     * - 대상이 이미 없거나(나감·내보내짐) 탈퇴 처리 중(목록에서 숨김)이면 PARTICIPANT_ALREADY_LEFT
     * - 대상에게 "참여하던 여행에서 내보내졌어요." 알림(제목 없음). 내보낸 사람·시각은 기록하지 않는다.
     */
    @Transactional
    public void kick(Long tripId, Long targetMemberId, Long ownerId) {
        tripAccessChecker.requireOwner(tripId, ownerId, ErrorCode.KICK_OWNER_ONLY);
        if (ownerId.equals(targetMemberId)) {
            throw new BusinessException(ErrorCode.OWNER_CANNOT_LEAVE);
        }
        tripMemberRepository.findByTripIdAndRoleForUpdate(tripId, TripMember.Role.OWNER) // 1) 소유자 행
                .filter(owner -> owner.getMemberId().equals(ownerId))
                .orElseThrow(() -> new BusinessException(ErrorCode.KICK_OWNER_ONLY)); // 잠그는 사이 소유권이 넘어감
        TripMember target = tripMemberRepository.findByTripIdAndMemberIdForUpdate(tripId, targetMemberId) // 2) 대상 행
                .orElseThrow(() -> new BusinessException(ErrorCode.PARTICIPANT_ALREADY_LEFT));
        boolean active = memberRepository.findById(targetMemberId).map(Member::isActive).orElse(false);
        if (!active) {
            throw new BusinessException(ErrorCode.PARTICIPANT_ALREADY_LEFT);
        }
        endParticipation(target);
        notificationService.notifyKicked(tripId, targetMemberId); // 실패해도 내보내기는 그대로(알림 서비스가 기록)
    }

    /**
     * TRP-05-03 여행 복원(B)에서 소유자를 뺀 참여 관계를 지우기 직전에, 그 참여자들의 개인 자료를 지운다.
     * ParticipantService.deleteParticipantsExceptOwner(⑤)가 같은 트랜잭션에서 부른다. 연결 종료는 하지 않는다
     * (휴지통으로 갈 때 이미 모두 끊김). 지운 회원 수를 돌려준다.
     */
    /**
     * ACC-06-03 탈퇴 2주 뒤 정리: 탈퇴 회원의 다른 사람 여행 참여 하나를 끊는다(개인 체크리스트·개인 경비·개인 출발 정보 → 참여 행).
     * A의 WithdrawalCleanupService가 회원 행을 잠근 트랜잭션 안에서만 부른다(없으면 오류). 권한 검사 없음.
     * 알림·연결 종료·소유권 이전 무효는 하지 않는다: 탈퇴할 때 로그인·연결이 모두 끝났고 대기 이전도 이미 무효로 했다.
     * 개인 경비는 회원 행보다 먼저 지워야 한다(CK_BUDGET_ITEM_01: 개인 경비는 만든 사람이 꼭 있어야 함).
     * 소유자 행(OWNER)은 지우지 않는다(B purgeForWithdrawal이 소유 여행을 이 행으로 찾음). 지운 참여 행 수(0 또는 1)를 돌려준다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int endParticipationForWithdrawalCleanup(Long tripId, Long memberId) {
        TripMember member = tripMemberRepository.findByTripIdAndMemberIdForUpdate(tripId, memberId).orElse(null);
        if (member == null || member.getRole() == TripMember.Role.OWNER) {
            return 0;
        }
        deletePersonalData(tripId, memberId);
        tripMemberRepository.delete(member);
        tripMemberRepository.flush();
        return 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int deletePersonalDataExceptOwner(Long tripId) {
        List<TripMember> others = tripMemberRepository.findByTripIdAndRoleNot(tripId, TripMember.Role.OWNER);
        others.forEach(member -> deletePersonalData(tripId, member.getMemberId()));
        return others.size();
    }

    // 참여 종료 한 명: 개인 자료 → 참여 행 → 연결 종료(커밋 뒤)
    private void endParticipation(TripMember member) {
        Long tripId = member.getTripId();
        Long memberId = member.getMemberId();
        deletePersonalData(tripId, memberId);
        tripMemberRepository.delete(member);
        tripMemberRepository.flush();
        // COL-05-03 참여 상실: 이 회원이 요청자·대상자인 대기 소유권 이전을 무효로 (요청 행은 잠금 순서 맨 마지막)
        ownershipTransferRepository.invalidatePendingOf(tripId, memberId, DateTimeUtil.now());
        syncService.disconnectFromTrip(tripId, memberId);
        // 남은 참여자 화면(참여자 목록·경비·체크리스트)이 다시 읽게 TRIP_INFO (12/7 D 제보)
        syncService.publishTripChange(tripId, ChangeType.TRIP_INFO, List.of(tripId), memberId);
    }

    private void deletePersonalData(Long tripId, Long memberId) {
        checklistService.deletePersonalItems(tripId, memberId);
        budgetService.deletePersonalItems(tripId, memberId);
        personalTransferService.deleteForMember(tripId, memberId);
    }
}
