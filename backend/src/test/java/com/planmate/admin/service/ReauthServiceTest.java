package com.planmate.admin.service;

import com.planmate.admin.dto.ReauthRequest;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ACC-07-03 관리자 본인 재확인 (DB 없이) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReauthServiceTest {

    private static final Long ADMIN = 1L;

    @Mock private AdminAccessChecker adminAccessChecker;
    @Mock private MemberRepository memberRepository;
    @Mock private PasswordEncoder passwordEncoder;

    @InjectMocks
    private ReauthService reauthService;

    @Test
    void 비밀번호가_맞으면_세션에_재확인을_남긴다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(memberRepository.findById(ADMIN)).willReturn(Optional.of(admin("{bcrypt}hash")));
        given(passwordEncoder.matches("Pm_right1!", "{bcrypt}hash")).willReturn(true);

        reauthService.reauthenticate(new ReauthRequest("Pm_right1!"));

        verify(adminAccessChecker).markReauthenticated(ADMIN);
    }

    @Test
    void 비밀번호가_틀리면_현재_비밀번호_불일치이고_재확인을_남기지_않는다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(memberRepository.findById(ADMIN)).willReturn(Optional.of(admin("{bcrypt}hash")));
        given(passwordEncoder.matches(any(), any())).willReturn(false);

        assertThatThrownBy(() -> reauthService.reauthenticate(new ReauthRequest("wrong")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.CURRENT_PASSWORD_MISMATCH);
        verify(adminAccessChecker, never()).markReauthenticated(any());
    }

    @Test
    void 서비스_비밀번호가_없는_소셜_관리자도_같은_문구() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(memberRepository.findById(ADMIN)).willReturn(Optional.of(admin(null)));

        assertThatThrownBy(() -> reauthService.reauthenticate(new ReauthRequest("any")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.CURRENT_PASSWORD_MISMATCH);
        verifyNoInteractions(passwordEncoder);
        verify(adminAccessChecker, never()).markReauthenticated(any());
    }

    @Test
    void 일반_회원은_ADMIN_ONLY이고_비밀번호를_비교하지_않는다() {
        given(adminAccessChecker.requireAdmin()).willThrow(new BusinessException(ErrorCode.ADMIN_ONLY));

        assertThatThrownBy(() -> reauthService.reauthenticate(new ReauthRequest("any")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.ADMIN_ONLY);
        verifyNoInteractions(memberRepository, passwordEncoder);
    }

    @Test
    void 입력값_문자열에_비밀번호가_나오지_않는다() {
        assertThat(new ReauthRequest("Pm_secret1!").toString()).doesNotContain("Pm_secret1!");
    }

    private static Member admin(String passwordHash) {
        Member member = passwordHash == null
                ? Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "운영자")
                : Member.createEmailMember("운영자", "admin@example.com", passwordHash);
        ReflectionTestUtils.setField(member, "memberId", ADMIN);
        ReflectionTestUtils.setField(member, "systemRole", Member.SystemRole.ADMIN);
        return member;
    }
}
