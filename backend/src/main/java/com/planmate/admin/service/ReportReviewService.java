package com.planmate.admin.service;

import com.planmate.admin.dto.ReportDetailResponse;
import com.planmate.admin.dto.ReportListResponse;
import com.planmate.admin.dto.ReportProcessRequest;
import com.planmate.admin.dto.ReportUnhideRequest;
import com.planmate.admin.entity.ReportAction;
import com.planmate.admin.entity.ReportAction.Decision;
import com.planmate.admin.repository.ReportActionRepository;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.dto.CommentAdminPreviewResponse;
import com.planmate.community.dto.PostAdminPreviewResponse;
import com.planmate.community.dto.ReportAdminResponse;
import com.planmate.community.entity.Report;
import com.planmate.community.service.PostCommentService;
import com.planmate.community.service.PublicPostQueryService;
import com.planmate.community.service.PublicPostService;
import com.planmate.community.service.ReportService;
import com.planmate.member.service.MemberService;
import com.planmate.notification.service.NotificationService;
import jakarta.persistence.PersistenceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 관리자 신고 검토 (ADM-02-01 목록, ADM-02-02 상세, ADM-02-03 처리·결과 알림, ADM-02-04 관리자 비공개 해제). 약속: contracts/admin.yaml
 * - 신고(REPORT)·게시물·댓글은 D 테이블이라 D 서비스(ReportService·PublicPostQueryService·PublicPostService·PostCommentService)로만 읽고 바꾼다.
 *   처리 이력(REPORT_ACTION)과 알림은 A가 한다.
 * - 모든 메서드는 AdminAccessChecker.requireAdmin()으로 DB의 관리자 역할을 다시 확인한다.
 *   처리·해제는 5분 안의 본인 재확인(ACC-07-03)이 더 필요하다.
 * - 같은 대상의 다른 신고는 자동으로 완료하지 않는다(정의서 ADM-02-03).
 * - 신고자 정보는 관리자 화면에만. 조치 대상(작성자)에게 신고자를 알리지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportReviewService {

    /** 탈퇴(처리 중 포함)했거나 회원 행이 지워진 신고자·작성자 표시 (ACC-06-03, D CommunityNicknames와 같은 문구) */
    public static final String WITHDRAWN_NICKNAME = "탈퇴한 회원";

    private final AdminAccessChecker adminAccessChecker;
    private final ReportService reportService; // D: 신고 목록·한 건·처리 직전 잠금
    private final PublicPostQueryService publicPostQueryService; // D: 게시물 지금 내용 (관리자용)
    private final PublicPostService publicPostService; // D: 관리자 비공개·해제
    private final PostCommentService postCommentService; // D: 댓글 지금 내용·관리자 삭제
    private final ReportActionRepository reportActionRepository;
    private final MemberService memberService; // 신고자·관리자 닉네임 (A)
    private final NotificationService notificationService;

    /**
     * ADM-02-01 신고 목록: 접수 오래된 순 20개씩(D findForAdmin). status가 비면 접수(RECEIVED), 대상 종류·사유가 비면 전체.
     * page는 0부터(음수는 컨트롤러가 막음).
     */
    @Transactional(readOnly = true)
    public PageResponse<ReportListResponse> search(Report.Status status, Report.TargetType targetType,
                                                   Report.Reason reason, int page) {
        adminAccessChecker.requireAdmin();
        PageResponse<ReportAdminResponse> found = reportService.findForAdmin(status, targetType, reason, page);
        return new PageResponse<>(found.content().stream().map(ReportListResponse::from).toList(), found.page(),
                found.size(), found.totalElements(), found.totalPages(), found.hasNext());
    }

    /**
     * ADM-02-02 신고 상세: 신고 사유·상세·접수 시각·신고자, 대상의 지금 내용, 처리 결과·해제 기록.
     * 없는 신고면 RESOURCE_NOT_ACCESSIBLE. 대상이 지워졌으면 targetDeleted=true("삭제된 대상").
     */
    @Transactional(readOnly = true)
    public ReportDetailResponse findDetail(Long reportId) {
        adminAccessChecker.requireAdmin();
        ReportAdminResponse report = reportService.findOneForAdmin(reportId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        PostAdminPreviewResponse post = null;
        CommentAdminPreviewResponse comment = null;
        if (report.targetType() == Report.TargetType.POST && report.postId() != null) {
            post = publicPostQueryService.previewForAdmin(report.postId()).orElse(null);
        } else if (report.targetType() == Report.TargetType.COMMENT && report.commentId() != null) {
            comment = postCommentService.previewForAdmin(report.commentId()).orElse(null);
        }
        boolean targetDeleted = post == null && comment == null;
        // 게시물이 신고 접수 뒤 수정됐는지 (댓글은 수정 시각이 없어 판단하지 않음)
        boolean changedAfterReport = post != null && post.updatedAt() != null
                && post.updatedAt().isAfter(report.createdAt());

        Optional<ReportAction> action = reportActionRepository.findFirstByReportIdOrderByActionIdDesc(reportId);
        Optional<ReportAction> unhide = action
                .filter(a -> a.getDecision() == Decision.HIDE && report.postId() != null)
                .flatMap(a -> reportActionRepository.findFirstByPostIdAndDecisionAndActionIdGreaterThanOrderByActionIdDesc(
                        report.postId(), Decision.UNHIDE, a.getActionId()));
        boolean canUnhide = action.map(a -> a.getDecision() == Decision.HIDE).orElse(false)
                && post != null && post.adminHidden();

        Set<Long> memberIds = new HashSet<>();
        memberIds.add(report.reporterId());
        action.ifPresent(a -> memberIds.add(a.getAdminId()));
        unhide.ifPresent(a -> memberIds.add(a.getAdminId()));
        memberIds.remove(null);
        Map<Long, String> nicknames = memberIds.isEmpty() ? Map.of() : memberService.findNicknames(memberIds);

        String reporterName = report.reporterId() == null ? null : nicknames.get(report.reporterId());
        return new ReportDetailResponse(report.reportId(), report.targetType(), report.reason(), report.detail(),
                report.status(), report.createdAt(),
                new ReportDetailResponse.Reporter(report.reporterId(), reporterName == null ? WITHDRAWN_NICKNAME : reporterName),
                targetDeleted, changedAfterReport, post, comment,
                action.map(a -> new ReportDetailResponse.Action(a.getDecision(), a.getReason(),
                        nicknameOf(nicknames, a.getAdminId()), a.getCreatedAt())).orElse(null),
                unhide.map(a -> new ReportDetailResponse.Unhide(a.getReason(), nicknameOf(nicknames, a.getAdminId()),
                        a.getCreatedAt())).orElse(null),
                canUnhide);
    }

    /**
     * ADM-02-03 신고 처리 (한 트랜잭션). 순서:
     * 관리자 → 재확인 → 신고 행 잠금(D lockForAdmin) → 이미 완료면 REPORT_ALREADY_PROCESSED → 결과·대상 검사 →
     * 대상 지금 내용 확인(없으면 REPORT_TARGET_CHANGED, 게시물은 expectedUpdatedAt과 updatedAt 비교) → 조치 행 저장 →
     * report.complete() → D 관리자 비공개·댓글 삭제 → flush(저장 실패를 여기서 REPORT_PROCESS_FAILED로) → 알림.
     * - 결과·대상: HIDE는 게시물만, DELETE는 댓글만(아니면 INVALID_INPUT). 대상이 남아 있으면 GONE 불가(INVALID_INPUT).
     *   신고 행의 대상 ID가 비었으면(그사이 지워짐) GONE만 되고, 다른 결과는 REPORT_TARGET_CHANGED(화면을 다시 읽게).
     * - complete()를 D 댓글 삭제보다 먼저 부른다: Report에 @DynamicUpdate가 없어 UPDATE가 COMMENT_ID까지 다시 쓰는데,
     *   댓글 DELETE(DB가 COMMENT_ID를 비움)보다 UPDATE가 뒤에 나가면 지워진 댓글 ID를 다시 써서 FK 위반이 난다.
     *   Hibernate는 한 번의 flush에서 INSERT → UPDATE → DELETE 순으로 보내므로, 이 순서면 중간 flush가 생겨도 안전하다.
     * - 알림 받을 ID(신고자·작성자)는 D를 부르기 전에 꺼내 둔다. 알림은 커밋 뒤 저장(NotificationService).
     *   신고자 → REPORT_RESULT, HIDE면 작성자 → POST_ADMIN_HIDDEN, DELETE면 작성자 → COMMENT_ADMIN_DELETED. 기각·GONE은 작성자 알림 없음.
     */
    @Transactional
    public void process(Long reportId, ReportProcessRequest request) {
        Long adminId = adminAccessChecker.requireAdmin();
        adminAccessChecker.requireRecentReauth(adminId);
        Report report = reportService.lockForAdmin(reportId);
        if (report.getStatus() == Report.Status.DONE) {
            throw new BusinessException(ErrorCode.REPORT_ALREADY_PROCESSED);
        }
        Decision decision = request.decision();
        boolean isPost = report.getTargetType() == Report.TargetType.POST;
        Long postId = report.getPostId();
        Long commentId = report.getCommentId();
        Long targetId = isPost ? postId : commentId;
        checkDecision(decision, isPost, targetId);

        Long authorId = null;
        if (targetId != null) {
            if (isPost) {
                PostAdminPreviewResponse post = publicPostQueryService.previewForAdmin(postId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.REPORT_TARGET_CHANGED));
                if (!Objects.equals(post.updatedAt(), request.expectedUpdatedAt())) {
                    throw new BusinessException(ErrorCode.REPORT_TARGET_CHANGED);
                }
                authorId = post.authorId();
            } else {
                authorId = postCommentService.previewForAdmin(commentId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.REPORT_TARGET_CHANGED))
                        .authorId();
            }
        }
        Long reporterId = report.getReporterId();
        LocalDateTime now = DateTimeUtil.now();

        reportActionRepository.save(ReportAction.ofReport(reportId,
                isPost ? ReportAction.TargetType.POST : ReportAction.TargetType.COMMENT, postId, commentId,
                decision, request.strippedReason(), adminId, now));
        report.complete();
        try {
            if (decision == Decision.HIDE) {
                publicPostService.hideByAdmin(postId);
            } else if (decision == Decision.DELETE) {
                postCommentService.deleteByAdmin(commentId);
            }
            reportActionRepository.flush();
        } catch (BusinessException e) {
            // D가 대상을 못 찾음(바로 앞에서 확인했지만 그사이 지워짐) → 다시 확인하게
            throw e.getErrorCode() == ErrorCode.RESOURCE_NOT_ACCESSIBLE
                    ? new BusinessException(ErrorCode.REPORT_TARGET_CHANGED) : e;
        } catch (DataAccessException | PersistenceException e) {
            // 신고 ID·결과·오류 종류만 남긴다(사유·내용·개인정보 금지). 트랜잭션은 롤백되어 부분 성공이 남지 않는다
            log.error("신고 처리 저장 실패: reportId={}, decision={}, reason={}", reportId, decision,
                    e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.REPORT_PROCESS_FAILED);
        }

        notificationService.notifyReportResult(reporterId, reportId);
        if (decision == Decision.HIDE) {
            notificationService.notifyPostAdminHidden(authorId, postId);
        } else if (decision == Decision.DELETE) {
            notificationService.notifyCommentAdminDeleted(authorId, commentId);
        }
    }

    /**
     * ADM-02-04 관리자 비공개 해제 (게시물). 순서: 관리자 → 재확인 → 게시물 지금 상태(없으면 UNHIDE_TARGET_GONE,
     * 관리자 비공개가 아니면 UNHIDE_STATE_CHANGED) → 조치 행(REPORT_ID 없음, POST, UNHIDE) 저장 → D 해제 → 작성자 알림.
     * 소유자가 비공개로 둔 게시물은 강제로 공개하지 않는다(D unhideByAdmin, "관리자 비공개 해제 · 비공개 유지").
     * 기존 신고 처리는 완료 상태 그대로 두고 해제 이력만 더한다.
     */
    @Transactional
    public void unhide(Long postId, ReportUnhideRequest request) {
        Long adminId = adminAccessChecker.requireAdmin();
        adminAccessChecker.requireRecentReauth(adminId);
        PostAdminPreviewResponse post = publicPostQueryService.previewForAdmin(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNHIDE_TARGET_GONE));
        if (!post.adminHidden()) {
            throw new BusinessException(ErrorCode.UNHIDE_STATE_CHANGED);
        }
        Long authorId = post.authorId();
        reportActionRepository.save(ReportAction.unhide(postId, request.strippedReason(), adminId, DateTimeUtil.now()));
        try {
            publicPostService.unhideByAdmin(postId);
        } catch (BusinessException e) {
            throw e.getErrorCode() == ErrorCode.RESOURCE_NOT_ACCESSIBLE
                    ? new BusinessException(ErrorCode.UNHIDE_TARGET_GONE) : e;
        }
        notificationService.notifyPostAdminUnhidden(authorId, postId);
    }

    // 결과와 대상 종류·대상 존재 여부가 맞는지
    private static void checkDecision(Decision decision, boolean isPost, Long targetId) {
        if (decision == Decision.UNHIDE) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 입력 검사에서 이미 막지만 한 번 더
        }
        if (targetId == null) {
            if (decision != Decision.GONE) {
                throw new BusinessException(ErrorCode.REPORT_TARGET_CHANGED); // 그사이 대상이 지워짐 → 다시 확인
            }
            return;
        }
        boolean mismatched = decision == Decision.GONE
                || (decision == Decision.HIDE && !isPost)
                || (decision == Decision.DELETE && isPost);
        if (mismatched) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private static String nicknameOf(Map<Long, String> nicknames, Long adminId) {
        return adminId == null ? null : nicknames.get(adminId);
    }
}
