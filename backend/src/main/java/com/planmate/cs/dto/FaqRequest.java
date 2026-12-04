package com.planmate.cs.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * ADM-04-01 FAQ 등록·수정 입력값 (contracts/cs.yaml FaqRequest).
 * 질문 2~500자(공백만 불가), 답변 5~3,000자(줄바꿈 허용), 공개 여부 필수.
 * 글자 수는 앞뒤 공백을 뺀 길이로 서버(FaqService)가 한 번 더 검사한다.
 */
public record FaqRequest(
        @NotBlank(message = QUESTION_LENGTH) @Size(min = 2, max = 500, message = QUESTION_LENGTH) String question,
        @NotBlank(message = ANSWER_LENGTH) @Size(min = 5, max = 3000, message = ANSWER_LENGTH) String answer,
        @NotNull Boolean isPublic) {

    public static final String QUESTION_LENGTH = "질문은 2~500자로 입력해 주세요.";
    public static final String ANSWER_LENGTH = "답변은 5~3,000자로 입력해 주세요.";

    /** ADM-04-01 목록에서 공개 여부만 바꾸기 (PATCH /api/admin/faqs/{faqId}/public) */
    public record PublicChange(@NotNull Boolean isPublic) {
    }
}
