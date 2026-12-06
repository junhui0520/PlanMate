package com.planmate.admin.dto;

import com.planmate.community.dto.ReportAdminResponse;
import com.planmate.community.entity.Report;

import java.time.LocalDateTime;

/**
 * ADM-02-01 관리자 신고 목록 한 줄 (Figma A-22). 대상 유형·사유·접수 시각·상태.
 * 신고자 정보는 목록에 넣지 않는다(상세에서 관리자만).
 *
 * @param targetDeleted 대상이 지워져 게시물 ID·댓글 ID가 비었으면 true ("삭제된 대상")
 */
public record ReportListResponse(Long reportId, Report.TargetType targetType, boolean targetDeleted,
                                 Report.Reason reason, Report.Status status, LocalDateTime createdAt) {

    public static ReportListResponse from(ReportAdminResponse r) {
        boolean deleted = r.targetType() == Report.TargetType.POST ? r.postId() == null : r.commentId() == null;
        return new ReportListResponse(r.reportId(), r.targetType(), deleted, r.reason(), r.status(), r.createdAt());
    }
}
