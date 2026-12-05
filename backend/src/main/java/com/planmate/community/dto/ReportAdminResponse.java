package com.planmate.community.dto;

import java.time.LocalDateTime;

import com.planmate.community.entity.Report;

/**
 * ADM-02-01 관리자 신고 목록 한 줄 (A의 관리자 신고 관리가 받는 값). 신고자 정보는 관리자 전용.
 * 대상이 지워졌으면 postId·commentId가 비어 있다(대상 종류는 남음) → A가 "삭제된 대상"으로 표시(ADM-02-02).
 */
public record ReportAdminResponse(
        Long reportId,
        Report.TargetType targetType,
        Long postId, // 게시물 신고일 때 (지워졌으면 null)
        Long commentId, // 댓글 신고일 때 (지워졌으면 null)
        Long reporterId, // 신고자 (탈퇴하면 null일 수 있음)
        Report.Reason reason,
        String detail, // 기타일 때만 1~300자
        Report.Status status,
        LocalDateTime createdAt) { // 접수 시각

    public static ReportAdminResponse from(Report r) {
        return new ReportAdminResponse(r.getReportId(), r.getTargetType(), r.getPostId(), r.getCommentId(),
                r.getReporterId(), r.getReason(), r.getDetail(), r.getStatus(), r.getCreatedAt());
    }
}
