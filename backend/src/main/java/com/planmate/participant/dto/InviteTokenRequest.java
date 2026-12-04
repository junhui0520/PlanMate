package com.planmate.participant.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 초대 토큰 (COL-02-01 초대 정보·COL-02-02 참여). 토큰은 주소·쿼리에 넣지 않고 요청 본문으로만 받는다
 * (거부 로그가 요청 경로를 남기므로, AGENTS §6 "초대 링크 말고 다른 URL에 토큰 금지").
 * 오류 응답에는 입력값을 담지 않는다(필드 오류는 문구만).
 */
public record InviteTokenRequest(
        @NotBlank(message = "입력값을 확인해 주세요.")
        @Size(max = 100, message = "입력값을 확인해 주세요.")
        String token
) {

    /** 로그·예외에 토큰이 찍히지 않게 */
    @Override
    public String toString() {
        return "InviteTokenRequest[token=***]";
    }
}
