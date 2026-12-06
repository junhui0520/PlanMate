package com.planmate.admin.service;

import com.planmate.admin.dto.RestrictionRequest;
import com.planmate.admin.dto.RestrictionRevokeRequest;
import com.planmate.admin.entity.MemberRestriction;
import com.planmate.admin.repository.MemberRestrictionRepository;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.dto.MyRestrictionResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 커뮤니티 이용 제한 설정·해제 (ADM-01-02·03), 내 제한 조회 (ADM-01-04 안내 띠). 약속: contracts/admin.yaml, member.yaml
 * - 설정·해제는 관리자 검사 → 5분 안의 본인 재확인(ACC-07-03, A-P12) 뒤에 한다.
 * - 기간 만료는 시간으로만 판정한다(만료 작업·만료 알림 없음, 12/6 결정).
 * - 대상 본인에게만 알림(A-P24): 제한 → COMMUNITY_RESTRICTED, 관리자 해제 → RESTRICTION_REVOKED.
 *   알림은 조치 트랜잭션이 커밋된 뒤 저장되고, 저장이 실패해도 조치는 성공으로 둔다(NotificationService 규칙).
 * - 이용 제한은 커뮤니티 쓰기만 막는다. 여행·AI·이전 기능에는 손대지 않는다(A-F05).
 */
@Service
@RequiredArgsConstructor
public class MemberRestrictionService {

    private final AdminAccessChecker adminAccessChecker;
    private final MemberRepository memberRepository;
    private final MemberRestrictionRepository memberRestrictionRepository;
    private final NotificationService notificationService;

    /**
     * ADM-01-02 이용 제한 설정. 지금 바로 시작(시작 = 서버 처리 시각, 종료 = 시작 + 기간). 반환: 새 제한 ID.
     * 순서: 관리자 → 재확인 → 회원 행 잠금 → 정상 회원인지 → 관리자 계정인지 → 활성 제한 재검사 → 저장 → 알림.
     * 회원 행을 먼저 잠가서 같은 회원에 대한 동시 제한·탈퇴(WithdrawalService도 회원 행을 먼저 잠금)가 차례로 처리된다.
     * - 대상이 없거나 탈퇴 처리 중 → RESOURCE_NOT_ACCESSIBLE
     * - 대상이 관리자(자기 자신 포함, 요청자는 관리자이므로) → RESTRICTION_ADMIN_TARGET
     * - 지금 제한 중 → RESTRICTION_ALREADY_ACTIVE (기간이 끝난 제한은 막지 않음)
     */
    @Transactional
    public Long restrict(Long memberId, RestrictionRequest request) {
        Long adminId = adminAccessChecker.requireAdmin();
        adminAccessChecker.requireRecentReauth(adminId);
        Member target = memberRepository.findByIdForUpdate(memberId)
                .filter(Member::isActive)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (target.isAdmin()) {
            throw new BusinessException(ErrorCode.RESTRICTION_ADMIN_TARGET);
        }
        LocalDateTime now = DateTimeUtil.now();
        if (memberRestrictionRepository.existsActive(memberId, now)) {
            throw new BusinessException(ErrorCode.RESTRICTION_ALREADY_ACTIVE);
        }
        MemberRestriction saved = memberRestrictionRepository.save(MemberRestriction.create(memberId,
                request.reasonCode(), request.strippedAdminNote(), now, now.plusDays(request.days()), adminId));
        notificationService.notifyRestricted(memberId, saved.getRestrictionId());
        return saved.getRestrictionId();
    }

    /**
     * ADM-01-03 관리자 해제. 종료 시각을 지금으로 바꾸고 해제한 관리자·해제 사유를 남긴다.
     * 순서: 관리자 → 재확인 → 정상 회원인지 → 제한 행 잠금 → 이미 해제됐는지 → 이미 끝났는지 → 해제 → 알림.
     * - 대상이 없거나 탈퇴 처리 중, 없는 제한·다른 회원의 제한 → RESOURCE_NOT_ACCESSIBLE
     * - 해제 사유가 이미 있음(다른 관리자가 먼저 해제) → RESTRICTION_ALREADY_PROCESSED
     *   (해제된 행도 종료 시각이 지났으므로 '이미 종료'보다 먼저 본다)
     * - 기간이 이미 끝남 → RESTRICTION_ALREADY_ENDED
     */
    @Transactional
    public void revoke(Long memberId, Long restrictionId, RestrictionRevokeRequest request) {
        Long adminId = adminAccessChecker.requireAdmin();
        adminAccessChecker.requireRecentReauth(adminId);
        memberRepository.findById(memberId)
                .filter(Member::isActive)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        MemberRestriction restriction = memberRestrictionRepository.findByIdForUpdate(restrictionId)
                .filter(r -> r.getMemberId().equals(memberId))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (restriction.isRevoked()) {
            throw new BusinessException(ErrorCode.RESTRICTION_ALREADY_PROCESSED);
        }
        LocalDateTime now = DateTimeUtil.now();
        if (!restriction.isActiveAt(now)) {
            throw new BusinessException(ErrorCode.RESTRICTION_ALREADY_ENDED);
        }
        restriction.revoke(now, adminId, request.strippedRevokeReason());
        notificationService.notifyRestrictionRevoked(memberId, restrictionId);
    }

    /**
     * ADM-01-04 내 지금 이용 제한 (커뮤니티 안내 띠). 제한이 없으면 empty → 띠를 그리지 않는다.
     * 종료 시각이 지나면 해제 작업을 기다리지 않고 바로 없음으로 판정한다. 관리자 메모는 주지 않는다.
     */
    @Transactional(readOnly = true)
    public Optional<MyRestrictionResponse> findMyActive(Long memberId) {
        return memberRestrictionRepository.findActive(memberId, DateTimeUtil.now()).stream()
                .findFirst()
                .map(MyRestrictionResponse::from);
    }
}
