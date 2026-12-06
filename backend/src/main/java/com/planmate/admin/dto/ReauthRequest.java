package com.planmate.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * ACC-07-03 운영 조치 전 본인 재확인 입력값. 관리자 ID는 받지 않고 로그인 세션에서만 정한다.
 * 비밀번호는 맞는지만 비교한다(trim 금지). 비었거나 64자를 넘으면 비교 없이 입력 오류.
 *
 * @param password 관리자 본인의 서비스 비밀번호
 */
public record ReauthRequest(
        @NotBlank(message = "입력값을 확인해 주세요.")
        @Size(max = 64, message = "입력값을 확인해 주세요.")
        String password
) {

    // 비밀번호를 로그에 남기지 않는다
    @Override
    public String toString() {
        return "ReauthRequest[password=***]";
    }
}
