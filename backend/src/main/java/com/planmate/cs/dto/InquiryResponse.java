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

    /** ADM-06-01 관리자 문의 목록 한 줄: "[오류] 지도가 안 떠요 · 지은 · 10.28 · 접수". 탈퇴 회원이면 "탈퇴한 회원" */
    public record AdminSummary(
            Long inquiryId,
            Inquiry.Category category,
            String title,
            String requesterName,
            String status,
            LocalDateTime createdAt) {

        public static AdminSummary of(Inquiry i, String requesterName) {
            return new AdminSummary(i.getInquiryId(), i.getCategory(), i.getTitle(), requesterName, statusOf(i),
                    i.getCreatedAt());
        }
    }

    /** ADM-06-02 관리자 문의 상세 (문의 + 답변 + 문의한 회원 닉네임) */
    public record AdminDetail(
            Long inquiryId,
            Inquiry.Category category,
            String title,
            String body,
            String status,
            String answer,
            String requesterName,
            LocalDateTime createdAt) {

        public static AdminDetail of(Inquiry i, String requesterName) {
            return new AdminDetail(i.getInquiryId(), i.getCategory(), i.getTitle(), i.getBody(), statusOf(i),
                    i.isAnswered() ? i.getAnswer() : null, requesterName, i.getCreatedAt());
        }
    }
}
