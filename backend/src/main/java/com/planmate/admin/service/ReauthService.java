package com.planmate.admin.service;

import com.planmate.admin.dto.ReauthRequest;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자 조치 전 본인 재확인 (ACC-07-03, A-P12). 약속: contracts/admin.yaml
 * - 비밀번호가 맞으면 서버 세션에 관리자 ID + 재확인 시각을 남긴다(AdminAccessChecker.markReauthenticated, 5분 유효).
 * - 틀리면 CURRENT_PASSWORD_MISMATCH. 서비스 비밀번호가 없는 소셜 관리자도 같은 문구(ACC-04-01과 같은 처리).
 * - 시도 횟수 제한은 두지 않는다(12/6 결정). 비밀번호는 로그·응답에 남기지 않는다.
 * 재확인이 필요한 동작: 이용 제한 설정·해제(ADM-01-02·03), 신고 처리·관리자 비공개 해제(ADM-02, 3단계).
 */
@Service
@RequiredArgsConstructor
public class ReauthService {

    private final AdminAccessChecker adminAccessChecker;
    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public void reauthenticate(ReauthRequest request) {
        Long adminId = adminAccessChecker.requireAdmin();
        Member admin = memberRepository.findById(adminId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        String hash = admin.getPasswordHash();
        if (hash == null || !passwordEncoder.matches(request.password(), hash)) {
            throw new BusinessException(ErrorCode.CURRENT_PASSWORD_MISMATCH);
        }
        adminAccessChecker.markReauthenticated(adminId);
    }
}
