package com.planmate.admin.dto;

import com.planmate.admin.entity.ReportAction;
import com.planmate.community.dto.CommentAdminPreviewResponse;
import com.planmate.community.dto.PostAdminPreviewResponse;
import com.planmate.community.entity.Report;

import java.time.LocalDateTime;

/**
 * ADM-02-02 신고 상세·현재 콘텐츠 (Figma A-23·24). 관리자 전용 정보(신고자·작성자)를 담는다.
 * 신고 당시 내용을 저장하지 않으므로 post·comment는 지금 내용이다(당시와 같다고 단정하지 않음).
 *
 * @param detail             기타일 때만 상세 내용
 * @param reporter           신고자 (회원 행이 지워졌으면 memberId null, 탈퇴면 nickname "탈퇴한 회원")
 * @param targetDeleted      대상이 지워졌으면 true → "대상이 삭제되어 현재 내용을 확인할 수 없어요."
 * @param changedAfterReport 게시물이 신고 접수 뒤 수정됐으면 true → "신고 이후 내용이 변경됐어요. 현재 내용을 확인해 주세요."
 *                           (댓글은 수정 시각이 없어 판단하지 않고 comment.edited로 "(수정됨)"만)
 * @param post               게시물 신고의 지금 내용 (댓글 신고·삭제된 대상이면 null). updatedAt을 처리 요청의 expectedUpdatedAt으로 돌려보낸다
 * @param comment            댓글 신고의 지금 내용 (게시물 신고·삭제된 대상이면 null)
 * @param action             처리 결과 (접수 상태면 null)
 * @param unhide             처리가 관리자 비공개(HIDE)였고 그 뒤 관리자 비공개를 해제했으면 해제 기록 (없으면 null)
 * @param canUnhide          처리가 HIDE이고 게시물이 지금 관리자 비공개면 true → [관리자 비공개 해제]
 */
public record ReportDetailResponse(Long reportId, Report.TargetType targetType, Report.Reason reason, String detail,
                                   Report.Status status, LocalDateTime createdAt, Reporter reporter,
                                   boolean targetDeleted, boolean changedAfterReport,
                                   PostAdminPreviewResponse post, CommentAdminPreviewResponse comment,
                                   Action action, Unhide unhide, boolean canUnhide) {

    /** 신고자 "회원 ID 14 · 닉네임" (회원 ID가 없으면 "회원 ID - · 탈퇴한 회원") */
    public record Reporter(Long memberId, String nickname) {
    }

    /** 처리 결과·사유·관리자·시각 (관리자가 지워졌거나 탈퇴 처리 중이면 adminNickname null → "-") */
    public record Action(ReportAction.Decision decision, String reason, String adminNickname, LocalDateTime at) {
    }

    /** 관리자 비공개 해제 기록 (게시물이 소유자 비공개면 화면이 "관리자 비공개 해제 · 비공개 유지") */
    public record Unhide(String reason, String adminNickname, LocalDateTime at) {
    }
}
