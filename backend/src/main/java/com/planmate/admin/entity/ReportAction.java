package com.planmate.admin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * REPORT_ACTION (신고·콘텐츠 조치). schema.sql 그대로 전체 칼럼. 신고 처리 결과(ADM-02-03)와 관리자 비공개 해제(ADM-02-04) 기록.
 * - 게시물 ID·댓글 ID는 둘 다 채우지 않는다(CK_REPORT_ACTION_01). 대상이 지워지면 DB가 그 ID를 비운다(대상 종류는 남음).
 * - 신고·게시물·댓글·관리자와 @ManyToOne으로 묶지 않고 ID 값만 들고 있는다(신고·게시물·댓글은 D 테이블).
 * - 한 번 남기면 고치지 않는다(이력). 시각은 코드에서 채운다(DB 기본값에 맡기지 않음).
 */
@Entity
@Table(name = "REPORT_ACTION")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportAction {

    /** 대상 종류 (DB설계서 허용값 POST, COMMENT) */
    public enum TargetType { POST, COMMENT }

    /**
     * 결정 (DB설계서 허용값 HIDE, DELETE, DISMISS, UNHIDE + GONE).
     * HIDE = 게시물 관리자 비공개, DELETE = 댓글 삭제, DISMISS = 기각, UNHIDE = 관리자 비공개 해제(신고 없음),
     * GONE = 대상이 이미 지워져 '대상 없음으로 종료'(정의서 A-P21 TARGET_GONE, 칸이 10자라 GONE으로 줄임 — 12/6 결정, 문서 PR 예정)
     */
    public enum Decision { HIDE, DELETE, DISMISS, UNHIDE, GONE }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_REPORT_ACTION_GENERATOR")
    @SequenceGenerator(name = "SEQ_REPORT_ACTION_GENERATOR", sequenceName = "SEQ_REPORT_ACTION", allocationSize = 1)
    @Column(name = "ACTION_ID")
    private Long actionId;

    // 신고 ID (비공개 해제처럼 신고 없이 한 조치면 null, 신고가 지워지면 DB가 비움)
    @Column(name = "REPORT_ID", updatable = false)
    private Long reportId;

    @Enumerated(EnumType.STRING)
    @Column(name = "TARGET_TYPE", nullable = false, length = 10, updatable = false)
    private TargetType targetType;

    @Column(name = "POST_ID", updatable = false)
    private Long postId;

    @Column(name = "COMMENT_ID", updatable = false)
    private Long commentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "DECISION", nullable = false, length = 10, updatable = false)
    private Decision decision;

    @Column(name = "REASON", length = 500, updatable = false)
    private String reason;

    // 관리자 회원 삭제 시 DB가 비움
    @Column(name = "ADMIN_ID", updatable = false)
    private Long adminId;

    @Column(name = "CREATED_AT", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * ADM-02-03 신고 처리 결과. 대상 ID는 신고 행에 남아 있는 값 그대로(지워진 대상이면 둘 다 null, GONE).
     */
    public static ReportAction ofReport(Long reportId, TargetType targetType, Long postId, Long commentId,
                                        Decision decision, String reason, Long adminId, LocalDateTime now) {
        ReportAction action = new ReportAction();
        action.reportId = reportId;
        action.targetType = targetType;
        action.postId = targetType == TargetType.POST ? postId : null;
        action.commentId = targetType == TargetType.COMMENT ? commentId : null;
        action.decision = decision;
        action.reason = reason;
        action.adminId = adminId;
        action.createdAt = now;
        return action;
    }

    /** ADM-02-04 관리자 비공개 해제 (신고 ID 없음, 게시물만) */
    public static ReportAction unhide(Long postId, String reason, Long adminId, LocalDateTime now) {
        return ofReport(null, TargetType.POST, postId, null, Decision.UNHIDE, reason, adminId, now);
    }
}
