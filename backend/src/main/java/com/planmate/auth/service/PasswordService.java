package com.planmate.auth.service;

import com.planmate.auth.client.MailClient;
import com.planmate.auth.dto.PasswordChangeRequest;
import com.planmate.auth.dto.PasswordResetRequest;
import com.planmate.auth.dto.VerificationConfirmResponse;
import com.planmate.auth.dto.VerificationSendResponse;
import com.planmate.auth.entity.EmailVerification.Purpose;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비밀번호 변경·재설정 (ACC-04-01~03).
 * - 재설정 응답은 계정이 있든 없든 같게 한다(ACC-04-02 "등록 여부·소셜 가입 여부 노출 금지", A-S04).
 * - 비밀번호·인증번호·확인값 원문은 저장·로그 금지(A-P02·A-P09).
 * - 모든 로그인 끝내기(A-F04)는 저장 트랜잭션이 커밋된 뒤 컨트롤러가 LoginService.endAllSessions로 부른다.
 */
@Service
@RequiredArgsConstructor
public class PasswordService {

    private final MemberRepository memberRepository;
    private final EmailVerificationService emailVerificationService;
    private final MailClient mailClient;
    private final PasswordEncoder passwordEncoder;
    private final AccountStatusChecker accountStatusChecker;

    /**
     * 재설정 인증번호 받기 (ACC-04-02).
     * 메일 설정이 없으면 누구에게나 RESET_MAIL_UNAVAILABLE(가장 먼저 검사, 번호를 만들지 않음).
     * 메일은 활성 이메일 회원에게만 보내고, 소셜·탈퇴 처리 중·없는 이메일도 같은 응답을 받는다(이 판정은 로그에 남기지 않음).
     */
    @Transactional
    public VerificationSendResponse sendResetCode(String email, String clientIp) {
        if (!mailClient.isConfigured()) {
            throw new BusinessException(ErrorCode.RESET_MAIL_UNAVAILABLE);
        }
        boolean deliverable = memberRepository.findByEmailNormalized(email)
                .filter(PasswordService::isActiveEmailMember)
                .isPresent();
        return emailVerificationService.sendPasswordResetCode(email, clientIp, deliverable);
    }

    /**
     * 재설정 인증번호 확인 (ACC-04-03 1~2단계). 성공하면 재설정 전용 일회 확인값(5분, A-P09).
     * 오입력 횟수가 예외 뒤에도 DB에 남도록 BusinessException으로는 롤백하지 않는다.
     * 오류는 재설정 문구로 바꿔 바로 다시 던진다(삼키지 않음).
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public VerificationConfirmResponse confirmResetCode(Long requestId, String code) {
        try {
            return emailVerificationService.confirm(Purpose.RESET_PASSWORD, requestId, code).response();
        } catch (BusinessException e) {
            throw switch (e.getErrorCode()) {
                case VERIFICATION_CODE_MISMATCH -> new BusinessException(ErrorCode.RESET_CODE_MISMATCH);
                case VERIFICATION_EXPIRED, VERIFICATION_ATTEMPTS_EXCEEDED -> new BusinessException(ErrorCode.RESET_EXPIRED);
                default -> e;
            };
        }
    }

    /**
     * 새 비밀번호 저장 (ACC-04-03 3~5단계). 확인값 소비와 비밀번호 저장은 한 트랜잭션이다.
     * 현재와 같은 비밀번호면 예외로 전체가 롤백되어 확인값 소비도 취소된다(5분 안에 다른 비밀번호로 다시 시도 가능).
     * 반환: 비밀번호를 바꾼 회원 ID (컨트롤러가 모든 로그인 끝내기에 씀)
     */
    @Transactional
    public Long resetPassword(PasswordResetRequest request) {
        try {
            emailVerificationService.consumeConfirmToken(Purpose.RESET_PASSWORD, request.email(), request.confirmToken());
        } catch (BusinessException e) {
            throw e.getErrorCode() == ErrorCode.VERIFICATION_EXPIRED ? new BusinessException(ErrorCode.RESET_EXPIRED) : e;
        }

        Member member = memberRepository.findByEmailNormalized(request.email())
                .filter(PasswordService::isActiveEmailMember)
                .orElseThrow(() -> new BusinessException(ErrorCode.PASSWORD_CHANGE_FAILED));

        // A-P09 현재 비밀번호와 같은 값 금지
        if (passwordEncoder.matches(request.newPassword(), member.getPasswordHash())) {
            throw new BusinessException(ErrorCode.PASSWORD_SAME_AS_CURRENT);
        }
        member.changePassword(passwordEncoder.encode(request.newPassword()), DateTimeUtil.now());
        return member.getMemberId();
    }

    /**
     * 로그인 상태 비밀번호 변경 (ACC-04-01). 회원은 로그인 세션으로만 정한다(다른 회원 ID 지정 불가).
     * 소셜 회원은 서비스 비밀번호가 없어서 현재 비밀번호 불일치와 같은 오류로 막는다(사용자 확정).
     * 반환: 비밀번호를 바꾼 회원 ID (컨트롤러가 모든 로그인 끝내기에 씀)
     */
    @Transactional
    public Long changePassword(PasswordChangeRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));

        if (member.getProvider() != Member.Provider.EMAIL || member.getPasswordHash() == null) {
            throw new BusinessException(ErrorCode.CURRENT_PASSWORD_MISMATCH);
        }
        if (!passwordEncoder.matches(request.currentPassword(), member.getPasswordHash())) {
            throw new BusinessException(ErrorCode.CURRENT_PASSWORD_MISMATCH);
        }
        // ACC-04-01 현재 비밀번호와 같은 값 금지
        if (passwordEncoder.matches(request.newPassword(), member.getPasswordHash())) {
            throw new BusinessException(ErrorCode.PASSWORD_SAME_AS_CURRENT);
        }
        member.changePassword(passwordEncoder.encode(request.newPassword()), DateTimeUtil.now());
        return memberId;
    }

    // 재설정 대상: 이메일 가입(PROVIDER = EMAIL) + 비밀번호 해시 있음 + 정상 계정
    private static boolean isActiveEmailMember(Member member) {
        return member.getProvider() == Member.Provider.EMAIL && member.getPasswordHash() != null && member.isActive();
    }
}
