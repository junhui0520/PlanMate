package com.planmate.cs.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * ADM-06-02 관리자 답변 등록·수정 입력값 (contracts/cs.yaml InquiryAnswerRequest).
 * 답변 5~3,000자(줄바꿈 허용). 앞뒤 공백을 지우고 제어문자를 공백으로 바꾼 뒤의 길이를 서버(InquiryService)가 한 번 더 검사한다.
 */
public record InquiryAnswerRequest(
        @NotBlank(message = ANSWER_LENGTH) String answer) {

    public static final String ANSWER_LENGTH = "답변은 5~3,000자로 입력해 주세요.";
}
