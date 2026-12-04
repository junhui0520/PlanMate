package com.planmate.cs.dto;

import java.time.LocalDateTime;

import com.planmate.cs.entity.Inquiry;

/**
 * 1:1 문의 하나 (ADM-05-02 상세, contracts/cs.yaml InquiryResponse).
 * status: RECEIVED(접수, 답변 전) / ANSWERED(답변 완료). answer는 답변 전이면 null.
 * 본문·답변은 줄바꿈 그대로의 글자(화면이 HTML로 해석하지 않고 글자로 보여 줌).
 */
public record InquiryResponse(
        Long inquiryId,
        Inquiry.Category category,
        String title,
        String body,
        String status,
        String answer,
        LocalDateTime createdAt) {

    public static final String RECEIVED = "RECEIVED";
    public static final String ANSWERED = "ANSWERED";

    public static InquiryResponse from(Inquiry i) {
        return new InquiryResponse(i.getInquiryId(), i.getCategory(), i.getTitle(), i.getBody(),
                statusOf(i), i.isAnswered() ? i.getAnswer() : null, i.getCreatedAt());
    }

    static String statusOf(Inquiry i) {
        return i.isAnswered() ? ANSWERED : RECEIVED;
    }

    /** ADM-05-02 내 문의 목록 한 줄 (유형 · 제목 · 상태 · 등록 시각). 본문·답변은 보내지 않음 */
    public record Summary(
            Long inquiryId,
            Inquiry.Category category,
            String title,
            String status,
            LocalDateTime createdAt) {

        public static Summary from(Inquiry i) {
            return new Summary(i.getInquiryId(), i.getCategory(), i.getTitle(), statusOf(i), i.getCreatedAt());
        }
    }
}
