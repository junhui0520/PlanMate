package com.planmate.auth.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 로그인 상태 비밀번호 변경 입력값 (ACC-04-01). 회원 ID는 받지 않고 로그인 세션에서만 정한다.
 * 새 비밀번호 규칙은 가입과 같다(A-F01·A-P01).
 */
public record PasswordChangeRequest(
        // 현재 비밀번호는 맞는지만 비교한다. 64자 초과는 비교 없이 입력 오류
        @NotBlank(message = SignupRequest.INVALID_INPUT_MESSAGE)
        @Size(max = 64, message = SignupRequest.INVALID_INPUT_MESSAGE)
        String currentPassword,

        // trim 금지. 초과값은 자르지 않고 오류 (A-P01)
        @NotNull(message = SignupRequest.PASSWORD_MESSAGE)
        @Pattern(regexp = SignupRequest.PASSWORD_PATTERN, message = SignupRequest.PASSWORD_MESSAGE)
        String newPassword,

        String newPasswordConfirm
) {

    /** 새 비밀번호 확인값과 완전 일치 (A-P01). 필드 오류 이름: newPasswordConfirmed */
    @AssertTrue(message = PasswordResetRequest.NEW_PASSWORD_CONFIRM_MESSAGE)
    public boolean isNewPasswordConfirmed() {
        return newPassword != null && newPassword.equals(newPasswordConfirm);
    }

    // 비밀번호를 로그에 남기지 않는다
    @Override
    public String toString() {
        return "PasswordChangeRequest[currentPassword=***, newPassword=***, newPasswordConfirm=***]";
    }
}
