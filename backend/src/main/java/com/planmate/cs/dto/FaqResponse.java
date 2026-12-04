package com.planmate.cs.dto;

import com.planmate.cs.entity.Faq;

/**
 * FAQ 한 개 (contracts/cs.yaml FaqResponse).
 * 사용자 화면(ADM-03-01)은 공개 FAQ만 받으므로 isPublic은 늘 true. 관리자 화면(ADM-04-01)은 공개·비공개 모두.
 * 답변은 줄바꿈 그대로의 글자(화면이 HTML로 해석하지 않고 글자로 보여 줌).
 */
public record FaqResponse(
        Long faqId,
        String question,
        String answer,
        boolean isPublic) {

    public static FaqResponse from(Faq f) {
        return new FaqResponse(f.getFaqId(), f.getQuestion(), f.getAnswer(), Boolean.TRUE.equals(f.getIsPublic()));
    }
}
