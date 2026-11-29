package com.planmate.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 소셜 인증 복귀 (ACC-03-01). 제공자가 콜백 주소로 준 인가 코드와 state를 화면이 그대로 넘긴다.
 * 인가 코드·state 원문은 로그에 남기지 않는다.
 */
public record OAuthCallbackRequest(
        @NotBlank(message = SignupRequest.INVALID_INPUT_MESSAGE)
        @Size(max = 512, message = SignupRequest.INVALID_INPUT_MESSAGE)
        String code,

        @NotBlank(message = SignupRequest.INVALID_INPUT_MESSAGE)
        @Size(max = 256, message = SignupRequest.INVALID_INPUT_MESSAGE)
        String state
) {

    @Override
    public String toString() {
        return "OAuthCallbackRequest[code=***, state=***]";
    }
}
