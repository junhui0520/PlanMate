package com.planmate.auth.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 비밀번호 재설정 입력값 (ACC-04-03). 인증번호 확인(ACC-04-02)에서 받은 일회 확인값과 새 비밀번호를 보낸다.
 * 이메일·비밀번호 규칙은 가입(SignupRequest)과 같다(A-F01·A-P01·A-P03).
 */
public record PasswordResetRequest(
        @NotBlank(message = SignupRequest.EMAIL_MESSAGE)
        @Size(max = SignupRequest.EMAIL_MAX_LENGTH, message = SignupRequest.EMAIL_MESSAGE)
        @Pattern(regexp = SignupRequest.EMAIL_PATTERN, message = SignupRequest.EMAIL_MESSAGE)
        String email,

        @NotBlank(message = SignupRequest.INVALID_INPUT_MESSAGE)
        @Size(max = 100, message = SignupRequest.INVALID_INPUT_MESSAGE)
        String confirmToken,

        // trim 금지. 초과값은 자르지 않고 오류 (A-P01)
        @NotNull(message = SignupRequest.PASSWORD_MESSAGE)
        @Pattern(regexp = SignupRequest.PASSWORD_PATTERN, message = SignupRequest.PASSWORD_MESSAGE)
        String newPassword,

        String newPasswordConfirm
) {

    /** ACC-04-01·03 새 비밀번호 확인값 불일치 문구 */
    public static final String NEW_PASSWORD_CONFIRM_MESSAGE = "새 비밀번호와 확인값이 일치하지 않아요.";

    public PasswordResetRequest {
        email = SignupRequest.normalizeEmail(email);
    }

    /** 새 비밀번호 확인값과 완전 일치 (A-P01). 필드 오류 이름: newPasswordConfirmed */
    @AssertTrue(message = NEW_PASSWORD_CONFIRM_MESSAGE)
    public boolean isNewPasswordConfirmed() {
        return newPassword != null && newPassword.equals(newPasswordConfirm);
    }

    // 이메일·확인값·비밀번호를 로그에 남기지 않는다
    @Override
    public String toString() {
        return "PasswordResetRequest[email=***, confirmToken=***, newPassword=***, newPasswordConfirm=***]";
    }
}
