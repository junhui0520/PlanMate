package com.planmate.auth.service;

import com.planmate.auth.dto.SignupRequest;
import com.planmate.auth.dto.SignupResponse;
import com.planmate.auth.dto.VerificationConfirmResponse;
import com.planmate.auth.dto.VerificationSendResponse;
import com.planmate.auth.entity.EmailVerification.Purpose;
import com.planmate.auth.service.EmailVerificationService.ConfirmResult;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.RejoinService;
import com.planmate.member.service.WithdrawalCleanupService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

/**
 * 이메일 가입 처리 (ACC-01-01·02·03·04).
 * 가입 직후 자동 로그인하지 않는다(화면이 로그인 화면으로 이동, A-P05).
 */
@Service
@RequiredArgsConstructor
public class SignupService {

    // MEMBER.EMAIL_NORMALIZED 유일 조건
    private static final String EMAIL_UNIQUE_CONSTRAINT = "UQ_MEMBER_01";

    private final EmailVerificationService emailVerificationService;
    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final RejoinService rejoinService; // A-U02 탈퇴 후 2주 안 재가입 복원 (A member)
    private final WithdrawalCleanupService withdrawalCleanupService; // 2주 지난 탈퇴 회원 정리 (A member)

    /** 가입 인증번호 발송 (ACC-01-02). 용도는 SIGNUP으로 고정 */
    public VerificationSendResponse sendCode(String email, String clientIp) {
        return emailVerificationService.send(Purpose.SIGNUP, email, clientIp);
    }

    /**
     * 가입 인증번호 확인 (ACC-01-03).
     * 이메일 소유가 확인된 뒤에만 기존 이메일 계정 여부를 알려 준다(ACC-01-04 I, 결정 3a).
     * 오입력 횟수가 예외 뒤에도 남도록 BusinessException으로는 롤백하지 않는다.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public VerificationConfirmResponse confirmCode(Long requestId, String code) {
        ConfirmResult result = emailVerificationService.confirm(Purpose.SIGNUP, requestId, code);
        // 정상 회원만 막는다. 탈퇴 처리 중(2주 안 = 복원, 2주 지남 = 정리 후 새 가입) 이메일은 가입을 이어 간다 (A-U02)
        if (memberRepository.findByEmailNormalized(result.email()).filter(Member::isActive).isPresent()) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_REGISTERED);
        }
        return result.response();
    }

    /**
     * 이메일 가입 완료 (ACC-01-04). 확인값 소비와 회원 저장은 한 트랜잭션이라 어느 쪽이 실패해도 둘 다 롤백된다.
     * 집 주소(필수, ACC-05-02)는 회원과 함께 저장한다. 위치 확인은 컨트롤러가 이 트랜잭션 전에 끝낸다.
     * 같은 이메일 회원을 잠가서 보고 나눈다 (A-U02, 정리 작업과 줄을 선다):
     * - 없음: 새 회원 / 정상(ACTIVE): EMAIL_ALREADY_REGISTERED
     * - 탈퇴 후 2주 안: 탈퇴 전 회원·여행 복원(RejoinService, 닉네임·집 주소·비밀번호는 새 값) → restored = true
     * - 탈퇴 후 2주 지남: 옛 회원을 먼저 정리(WithdrawalCleanupService)한 뒤 새 회원
     */
    @Transactional
    public SignupResponse signup(SignupRequest request) {
        emailVerificationService.consumeConfirmToken(Purpose.SIGNUP, request.email(), request.confirmToken());

        HomeAddressRequest home = request.homeAddress();
        Optional<Member> existing = memberRepository.findByEmailNormalizedForUpdate(request.email());
        if (existing.isPresent()) {
            Member old = existing.get();
            if (old.isActive()) {
                throw new BusinessException(ErrorCode.EMAIL_ALREADY_REGISTERED);
            }
            LocalDateTime now = DateTimeUtil.now();
            if (old.isRejoinable(now)) {
                rejoinService.restore(old, request.nickname(), home, passwordEncoder.encode(request.password()), now);
                return new SignupResponse(true);
            }
            withdrawalCleanupService.purgeWithinSignup(old); // 2주 지남: 옛 회원 행까지 지운 뒤 아래에서 새로 만든다
        }

        Member member = Member.createEmailMember(request.nickname(), request.email(),
                passwordEncoder.encode(request.password()));
        member.changeHomeAddress(home.zipCode(), home.address(), home.addressDetail());
        try {
            memberRepository.saveAndFlush(member);
        } catch (DataIntegrityViolationException e) {
            // 동시에 같은 이메일로 가입한 경우만 409로 바꾸고, 다른 제약 위반은 공통 처리(500)로 보낸다
            if (isEmailUniqueViolation(e)) {
                throw new BusinessException(ErrorCode.EMAIL_ALREADY_REGISTERED);
            }
            throw e;
        }
        return new SignupResponse(false);
    }

    // 원인 예외 메시지에 UQ_MEMBER_01이 있는지 (Oracle: ORA-00001 unique constraint (스키마.UQ_MEMBER_01) violated)
    private static boolean isEmailUniqueViolation(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.toUpperCase(Locale.ROOT).contains(EMAIL_UNIQUE_CONSTRAINT)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
