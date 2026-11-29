package com.planmate.auth.dto;

import jakarta.validation.constraints.Size;

/**
 * 소셜 로그인 시작 (ACC-03-01). returnTo는 로그인 뒤 돌아갈 서비스 안 주소(선택).
 * 허용 규칙에 어긋난 값은 오류 없이 버린다(OAuthService).
 */
public record OAuthStartRequest(
        @Size(max = 500, message = SignupRequest.INVALID_INPUT_MESSAGE)
        String returnTo
) {
}
