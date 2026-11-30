package com.planmate.auth.service;

import com.planmate.auth.client.MailClient;
import com.planmate.auth.dto.PasswordChangeRequest;
import com.planmate.auth.dto.PasswordResetRequest;
import com.planmate.auth.dto.VerificationConfirmResponse;
import com.planmate.auth.dto.VerificationSendResponse;
import com.planmate.auth.entity.EmailVerification.Purpose;
import com.planmate.auth.service.EmailVerificationService.ConfirmResult;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ACC-04-01~03 비밀번호 변경·재설정 (DB 없이, 인증번호 처리는 가짜) */
@ExtendWith(MockitoExtension.class)
class PasswordServiceTest {

    private static final String EMAIL = "user@example.com";
    private static final String IP = "203.0.113.7";
    private static final String CURRENT = "Abcd1234!";
    private static final String NEW = "Newpass12#";
    private static final String HASH = "{bcrypt}stored";
    private static final String NEW_HASH = "{bcrypt}new";

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private EmailVerificationService emailVerificationService;

    @Mock
    private MailClient mailClient;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AccountStatusChecker accountStatusChecker;

    private PasswordService service;

    @BeforeEach
    void setUp() {
        service = new PasswordService(memberRepository, emailVerificationService, mailClient, passwordEncoder,
                accountStatusChecker);
    }

    // ===== 재설정 번호 받기 (ACC-04-02) =====

    @Test
    void 메일_설정이_없으면_RESET_MAIL_UNAVAILABLE이고_번호를_만들지_않는다() {
        given(mailClient.isConfigured()).willReturn(false);

        assertDenied(() -> service.sendResetCode(EMAIL, IP), ErrorCode.RESET_MAIL_UNAVAILABLE);
        verifyNoInteractions(emailVerificationService, memberRepository);
    }

    @Test
    void 활성_이메일_회원이면_deliverable_true이고_응답을_그대로_돌려준다() {
        given(mailClient.isConfigured()).willReturn(true);
        given(memberRepository.findByEmailNormalized(EMAIL)).willReturn(Optional.of(emailMember(Member.Status.ACTIVE)));
        VerificationSendResponse expected = new VerificationSendResponse(7L, 300, 60);
        given(emailVerificationService.sendPasswordResetCode(EMAIL, IP, true)).willReturn(expected);

        assertThat(service.sendResetCode(EMAIL, IP)).isSameAs(expected);
    }

    @Test
    void 없는_이메일이면_deliverable_false() {
        assertNotDeliverable(Optional.empty());
    }

    @Test
    void 소셜_회원이면_deliverable_false() {
        assertNotDeliverable(Optional.of(socialMember()));
    }

    @Test
    void 탈퇴_처리_중_회원이면_deliverable_false() {
        assertNotDeliverable(Optional.of(emailMember(Member.Status.WITHDRAWN)));
    }

    // ===== 재설정 번호 확인 (ACC-04-03) =====

    @Test
    void 번호_확인_성공은_확인값을_그대로_돌려준다() {
        VerificationConfirmResponse response = new VerificationConfirmResponse("token", 300);
        given(emailVerificationService.confirm(Purpose.RESET_PASSWORD, 7L, "012345"))
                .willReturn(new ConfirmResult(EMAIL, response));

        assertThat(service.confirmResetCode(7L, "012345")).isSameAs(response);
    }

    @Test
    void 틀린_번호는_RESET_CODE_MISMATCH() {
        givenConfirmThrows(ErrorCode.VERIFICATION_CODE_MISMATCH);
        assertDenied(() -> service.confirmResetCode(7L, "999999"), ErrorCode.RESET_CODE_MISMATCH);
    }

    @Test
    void 만료된_번호는_RESET_EXPIRED() {
        givenConfirmThrows(ErrorCode.VERIFICATION_EXPIRED);
        assertDenied(() -> service.confirmResetCode(7L, "999999"), ErrorCode.RESET_EXPIRED);
    }

    @Test
    void 오입력_5회도_RESET_EXPIRED() {
        givenConfirmThrows(ErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);
        assertDenied(() -> service.confirmResetCode(7L, "999999"), ErrorCode.RESET_EXPIRED);
    }

    // ===== 새 비밀번호 저장 (ACC-04-03) =====

    @Test
    void 확인값이_만료됐거나_틀리면_RESET_EXPIRED() {
        willThrow(new BusinessException(ErrorCode.VERIFICATION_EXPIRED))
                .given(emailVerificationService).consumeConfirmToken(Purpose.RESET_PASSWORD, EMAIL, "token");

        assertDenied(() -> service.resetPassword(resetRequest()), ErrorCode.RESET_EXPIRED);
        verify(memberRepository, never()).findByEmailNormalized(anyString());
    }

    @Test
    void 확인값은_맞는데_활성_이메일_회원이_없으면_PASSWORD_CHANGE_FAILED() {
        given(memberRepository.findByEmailNormalized(EMAIL)).willReturn(Optional.of(emailMember(Member.Status.WITHDRAWN)));
        assertDenied(() -> service.resetPassword(resetRequest()), ErrorCode.PASSWORD_CHANGE_FAILED);

        given(memberRepository.findByEmailNormalized(EMAIL)).willReturn(Optional.empty());
        assertDenied(() -> service.resetPassword(resetRequest()), ErrorCode.PASSWORD_CHANGE_FAILED);
    }

    @Test
    void 현재와_같은_비밀번호로_재설정하면_PASSWORD_SAME_AS_CURRENT이고_바꾸지_않는다() {
        Member member = emailMember(Member.Status.ACTIVE);
        given(memberRepository.findByEmailNormalized(EMAIL)).willReturn(Optional.of(member));
        given(passwordEncoder.matches(NEW, HASH)).willReturn(true);

        assertDenied(() -> service.resetPassword(resetRequest()), ErrorCode.PASSWORD_SAME_AS_CURRENT);
        verify(passwordEncoder, never()).encode(anyString());
        assertThat(member.getPasswordHash()).isEqualTo(HASH);
        assertThat(member.getPasswordChangedAt()).isNull();
    }

    @Test
    void 재설정_성공하면_새_해시와_변경_시각을_저장하고_회원_ID를_돌려준다() {
        Member member = emailMember(Member.Status.ACTIVE);
        given(memberRepository.findByEmailNormalized(EMAIL)).willReturn(Optional.of(member));
        given(passwordEncoder.matches(NEW, HASH)).willReturn(false);
        given(passwordEncoder.encode(NEW)).willReturn(NEW_HASH);

        assertThat(service.resetPassword(resetRequest())).isEqualTo(1L);
        verify(emailVerificationService).consumeConfirmToken(Purpose.RESET_PASSWORD, EMAIL, "token");
        assertThat(member.getPasswordHash()).isEqualTo(NEW_HASH);
        assertThat(member.getPasswordChangedAt()).isNotNull();
    }

    // ===== 로그인 상태 변경 (ACC-04-01) =====

    @Test
    void 비로그인이면_LOGIN_REQUIRED가_그대로_나간다() {
        given(accountStatusChecker.requireLoginMemberId()).willThrow(new BusinessException(ErrorCode.LOGIN_REQUIRED));

        assertDenied(() -> service.changePassword(changeRequest(CURRENT)), ErrorCode.LOGIN_REQUIRED);
        verifyNoInteractions(memberRepository, passwordEncoder);
    }

    @Test
    void 소셜_회원은_CURRENT_PASSWORD_MISMATCH() {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        given(memberRepository.findById(1L)).willReturn(Optional.of(socialMember()));

        assertDenied(() -> service.changePassword(changeRequest(CURRENT)), ErrorCode.CURRENT_PASSWORD_MISMATCH);
        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void 현재_비밀번호가_틀리면_CURRENT_PASSWORD_MISMATCH() {
        Member member = givenLoginMember();
        given(passwordEncoder.matches("Wrong123!", HASH)).willReturn(false);

        assertDenied(() -> service.changePassword(changeRequest("Wrong123!")), ErrorCode.CURRENT_PASSWORD_MISMATCH);
        assertThat(member.getPasswordHash()).isEqualTo(HASH);
    }

    @Test
    void 새_비밀번호가_현재와_같으면_PASSWORD_SAME_AS_CURRENT() {
        Member member = givenLoginMember();
        given(passwordEncoder.matches(CURRENT, HASH)).willReturn(true);

        assertDenied(() -> service.changePassword(new PasswordChangeRequest(CURRENT, CURRENT, CURRENT)),
                ErrorCode.PASSWORD_SAME_AS_CURRENT);
        verify(passwordEncoder, never()).encode(anyString());
        assertThat(member.getPasswordHash()).isEqualTo(HASH);
    }

    @Test
    void 변경_성공하면_새_해시와_변경_시각을_저장하고_회원_ID를_돌려준다() {
        Member member = givenLoginMember();
        given(passwordEncoder.matches(CURRENT, HASH)).willReturn(true);
        given(passwordEncoder.matches(NEW, HASH)).willReturn(false);
        given(passwordEncoder.encode(NEW)).willReturn(NEW_HASH);

        assertThat(service.changePassword(changeRequest(CURRENT))).isEqualTo(1L);
        assertThat(member.getPasswordHash()).isEqualTo(NEW_HASH);
        assertThat(member.getPasswordChangedAt()).isNotNull();
    }

    // ===== 도우미 =====

    private void assertNotDeliverable(Optional<Member> found) {
        given(mailClient.isConfigured()).willReturn(true);
        given(memberRepository.findByEmailNormalized(EMAIL)).willReturn(found);
        VerificationSendResponse expected = new VerificationSendResponse(8L, 300, 60);
        given(emailVerificationService.sendPasswordResetCode(EMAIL, IP, false)).willReturn(expected);

        assertThat(service.sendResetCode(EMAIL, IP)).isSameAs(expected);
        verify(emailVerificationService, never()).sendPasswordResetCode(anyString(), anyString(), eq(true));
    }

    private void givenConfirmThrows(ErrorCode code) {
        given(emailVerificationService.confirm(eq(Purpose.RESET_PASSWORD), eq(7L), anyString()))
                .willThrow(new BusinessException(code));
    }

    private Member givenLoginMember() {
        Member member = emailMember(Member.Status.ACTIVE);
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        given(memberRepository.findById(1L)).willReturn(Optional.of(member));
        return member;
    }

    private static Member emailMember(Member.Status status) {
        Member member = Member.createEmailMember("테스트용", EMAIL, HASH);
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }

    private static Member socialMember() {
        Member member = Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "테스트용");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        return member;
    }

    private static PasswordResetRequest resetRequest() {
        return new PasswordResetRequest(EMAIL, "token", NEW, NEW);
    }

    private static PasswordChangeRequest changeRequest(String current) {
        return new PasswordChangeRequest(current, NEW, NEW);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(expected);
    }
}
