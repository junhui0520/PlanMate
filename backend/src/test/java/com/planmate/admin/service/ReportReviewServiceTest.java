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
import com.planmate.community.dto.AdminCommentDeletedResponse;
import com.planmate.community.dto.AdminPostStateResponse;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ADM-02-01~04 관리자 신고 목록·상세·처리·관리자 비공개 해제 (DB 없이) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReportReviewServiceTest {

    private static final Long ADMIN = 1L;
    private static final Long REPORTER = 14L;
    private static final Long AUTHOR = 7L;
    private static final Long POST = 9L;
    private static final Long COMMENT = 55L;
    private static final Long REPORT = 31L;
    private static final LocalDateTime REPORTED_AT = LocalDateTime.of(2026, 12, 5, 10, 0);
    private static final LocalDateTime UPDATED_AT = LocalDateTime.of(2026, 12, 4, 9, 30, 15, 123456000);

    @Mock private AdminAccessChecker adminAccessChecker;
    @Mock private ReportService reportService;
    @Mock private PublicPostQueryService publicPostQueryService;
    @Mock private PublicPostService publicPostService;
    @Mock private PostCommentService postCommentService;
    @Mock private ReportActionRepository reportActionRepository;
    @Mock private MemberService memberService;
    @Mock private NotificationService notificationService;

    @InjectMocks
    private ReportReviewService service;

    // ===== ADM-02-01 목록

    @Test
    void 목록은_D_목록을_그대로_넘기고_삭제된_대상을_표시한다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(reportService.findForAdmin(Report.Status.RECEIVED, Report.TargetType.COMMENT, Report.Reason.SPAM, 1))
                .willReturn(new PageResponse<>(List.of(
                        new ReportAdminResponse(REPORT, Report.TargetType.COMMENT, null, null, REPORTER,
                                Report.Reason.SPAM, null, Report.Status.RECEIVED, REPORTED_AT),
                        new ReportAdminResponse(32L, Report.TargetType.POST, POST, null, REPORTER,
                                Report.Reason.SPAM, null, Report.Status.RECEIVED, REPORTED_AT)),
                        1, 20, 22, 2, false));

        PageResponse<ReportListResponse> page = service.search(Report.Status.RECEIVED, Report.TargetType.COMMENT,
                Report.Reason.SPAM, 1);

        assertThat(page.content()).extracting(ReportListResponse::targetDeleted).containsExactly(true, false);
        assertThat(page.totalElements()).isEqualTo(22);
        assertThat(page.page()).isEqualTo(1);
    }

    @Test
    void 일반_회원은_목록_상세를_볼_수_없다() {
        given(adminAccessChecker.requireAdmin()).willThrow(new BusinessException(ErrorCode.ADMIN_ONLY));

        assertCode(() -> service.search(null, null, null, 0), ErrorCode.ADMIN_ONLY);
        assertCode(() -> service.findDetail(REPORT), ErrorCode.ADMIN_ONLY);
        verifyNoInteractions(reportService);
    }

    // ===== ADM-02-02 상세

    @Test
    void 상세는_신고자_지금_내용_신고_뒤_수정_여부를_준다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(reportService.findOneForAdmin(REPORT)).willReturn(Optional.of(postReport(POST, Report.Status.RECEIVED)));
        PostAdminPreviewResponse post = postPreview(true, false, REPORTED_AT.plusHours(1)); // 신고 뒤 수정
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(post));
        given(memberService.findNicknames(any())).willReturn(Map.of(REPORTER, "pm3test"));

        ReportDetailResponse detail = service.findDetail(REPORT);

        assertThat(detail.reporter()).isEqualTo(new ReportDetailResponse.Reporter(REPORTER, "pm3test"));
        assertThat(detail.post()).isEqualTo(post);
        assertThat(detail.comment()).isNull();
        assertThat(detail.targetDeleted()).isFalse();
        assertThat(detail.changedAfterReport()).isTrue();
        assertThat(detail.action()).isNull();
        assertThat(detail.canUnhide()).isFalse();
    }

    @Test
    void 상세에서_대상이_지워졌거나_신고자가_탈퇴했으면() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(reportService.findOneForAdmin(REPORT)).willReturn(Optional.of(new ReportAdminResponse(REPORT,
                Report.TargetType.COMMENT, null, null, null, Report.Reason.ETC, "상세", Report.Status.RECEIVED, REPORTED_AT)));
        given(reportService.findOneForAdmin(32L)).willReturn(Optional.of(new ReportAdminResponse(32L,
                Report.TargetType.COMMENT, null, COMMENT, REPORTER, Report.Reason.ABUSE, null, Report.Status.RECEIVED,
                REPORTED_AT)));
        given(postCommentService.previewForAdmin(COMMENT)).willReturn(Optional.empty()); // 그사이 지워짐
        given(memberService.findNicknames(any())).willReturn(Map.of()); // 탈퇴 처리 중

        ReportDetailResponse gone = service.findDetail(REPORT);
        assertThat(gone.targetDeleted()).isTrue();
        assertThat(gone.reporter()).isEqualTo(new ReportDetailResponse.Reporter(null, "탈퇴한 회원"));
        assertThat(gone.detail()).isEqualTo("상세");
        verify(postCommentService, never()).previewForAdmin(null);

        ReportDetailResponse withdrawn = service.findDetail(32L);
        assertThat(withdrawn.targetDeleted()).isTrue();
        assertThat(withdrawn.reporter()).isEqualTo(new ReportDetailResponse.Reporter(REPORTER, "탈퇴한 회원"));
    }

    @Test
    void 처리된_신고는_결과와_해제_기록_해제_가능_여부를_준다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(reportService.findOneForAdmin(REPORT)).willReturn(Optional.of(postReport(POST, Report.Status.DONE)));
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(false, true, null)));
        ReportAction hide = action(100L, Decision.HIDE, ADMIN, "광고 확인");
        given(reportActionRepository.findFirstByReportIdOrderByActionIdDesc(REPORT)).willReturn(Optional.of(hide));
        given(reportActionRepository.findFirstByPostIdAndDecisionAndActionIdGreaterThanOrderByActionIdDesc(
                POST, Decision.UNHIDE, 100L)).willReturn(Optional.empty());
        given(memberService.findNicknames(any())).willReturn(Map.of(REPORTER, "pm3test", ADMIN, "운영자"));

        ReportDetailResponse hidden = service.findDetail(REPORT);
        assertThat(hidden.action().decision()).isEqualTo(Decision.HIDE);
        assertThat(hidden.action().adminNickname()).isEqualTo("운영자");
        assertThat(hidden.canUnhide()).isTrue();
        assertThat(hidden.unhide()).isNull();
        assertThat(hidden.changedAfterReport()).isFalse(); // 수정한 적 없음

        // 해제 뒤: 관리자 비공개 아님 → 해제 기록, 버튼 없음 (소유자 비공개 유지는 post.isPublic=false로 화면이 표시)
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(false, false, null)));
        given(reportActionRepository.findFirstByPostIdAndDecisionAndActionIdGreaterThanOrderByActionIdDesc(
                POST, Decision.UNHIDE, 100L)).willReturn(Optional.of(action(101L, Decision.UNHIDE, 2L, "오처리")));
        ReportDetailResponse unhidden = service.findDetail(REPORT);
        assertThat(unhidden.canUnhide()).isFalse();
        assertThat(unhidden.unhide().reason()).isEqualTo("오처리");
        assertThat(unhidden.unhide().adminNickname()).isNull(); // 지워진 관리자 → "-"
    }

    @Test
    void 없는_신고는_404() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(reportService.findOneForAdmin(99L)).willReturn(Optional.empty());

        assertCode(() -> service.findDetail(99L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
    }

    // ===== ADM-02-03 처리

    @Test
    void 게시물_HIDE_조치_행_완료_D_비공개_flush_알림_순서() {
        givenAdmin();
        Report report = lockedPost();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, false, UPDATED_AT)));
        given(publicPostService.hideByAdmin(POST)).willReturn(new AdminPostStateResponse(POST, 3L, AUTHOR, true, true));

        service.process(REPORT, new ReportProcessRequest(Decision.HIDE, "  광고 링크 확인  ", UPDATED_AT));

        ReportAction saved = savedAction();
        assertThat(saved.getReportId()).isEqualTo(REPORT);
        assertThat(saved.getTargetType()).isEqualTo(ReportAction.TargetType.POST);
        assertThat(saved.getPostId()).isEqualTo(POST);
        assertThat(saved.getCommentId()).isNull();
        assertThat(saved.getDecision()).isEqualTo(Decision.HIDE);
        assertThat(saved.getReason()).isEqualTo("광고 링크 확인");
        assertThat(saved.getAdminId()).isEqualTo(ADMIN);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(report.getStatus()).isEqualTo(Report.Status.DONE);
        InOrder order = inOrder(adminAccessChecker, reportService, reportActionRepository, publicPostService,
                notificationService);
        order.verify(adminAccessChecker).requireRecentReauth(ADMIN);
        order.verify(reportService).lockForAdmin(REPORT);
        order.verify(reportActionRepository).save(any());
        order.verify(publicPostService).hideByAdmin(POST);
        order.verify(reportActionRepository).flush();
        order.verify(notificationService).notifyReportResult(REPORTER, REPORT);
        order.verify(notificationService).notifyPostAdminHidden(AUTHOR, POST);
    }

    @Test
    void 댓글_DELETE는_complete를_D_삭제보다_먼저_부르고_작성자에게_알린다() {
        givenAdmin();
        Report report = lockedComment();
        given(postCommentService.previewForAdmin(COMMENT)).willReturn(Optional.of(commentPreview()));
        // D 삭제가 불릴 때 신고가 이미 완료로 바뀌어 있어야 한다(UPDATE가 DELETE보다 먼저 나가게)
        given(postCommentService.deleteByAdmin(COMMENT)).willAnswer(inv -> {
            assertThat(report.getStatus()).isEqualTo(Report.Status.DONE);
            return new AdminCommentDeletedResponse(COMMENT, POST, AUTHOR);
        });

        service.process(REPORT, new ReportProcessRequest(Decision.DELETE, "욕설 확인", null));

        ReportAction saved = savedAction();
        assertThat(saved.getTargetType()).isEqualTo(ReportAction.TargetType.COMMENT);
        assertThat(saved.getCommentId()).isEqualTo(COMMENT);
        assertThat(saved.getPostId()).isNull();
        verify(postCommentService).deleteByAdmin(COMMENT);
        verify(notificationService).notifyReportResult(REPORTER, REPORT);
        verify(notificationService).notifyCommentAdminDeleted(AUTHOR, COMMENT);
        verify(notificationService, never()).notifyPostAdminHidden(any(), any());
    }

    @Test
    void 기각은_D를_바꾸지_않고_신고자에게만_알린다() {
        givenAdmin();
        Report postReport = lockedPost();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, false, null)));

        service.process(REPORT, new ReportProcessRequest(Decision.DISMISS, "위반 아님", null));

        assertThat(savedAction().getDecision()).isEqualTo(Decision.DISMISS);
        assertThat(postReport.getStatus()).isEqualTo(Report.Status.DONE);
        verify(publicPostService, never()).hideByAdmin(any());
        verify(postCommentService, never()).deleteByAdmin(any());
        verify(notificationService).notifyReportResult(REPORTER, REPORT);
        verify(notificationService, never()).notifyPostAdminHidden(any(), any());
        verify(notificationService, never()).notifyCommentAdminDeleted(any(), any());
    }

    @Test
    void 대상이_지워졌으면_GONE으로만_끝내고_작성자_알림은_없다() {
        givenAdmin();
        Report report = locked(Report.ofComment(COMMENT, REPORTER, Report.Reason.SPAM, null));
        ReflectionTestUtils.setField(report, "commentId", null); // 댓글이 지워져 DB가 비움

        service.process(REPORT, new ReportProcessRequest(Decision.GONE, "이미 삭제됨", null));

        ReportAction saved = savedAction();
        assertThat(saved.getDecision()).isEqualTo(Decision.GONE);
        assertThat(saved.getTargetType()).isEqualTo(ReportAction.TargetType.COMMENT);
        assertThat(saved.getPostId()).isNull();
        assertThat(saved.getCommentId()).isNull();
        assertThat(report.getStatus()).isEqualTo(Report.Status.DONE);
        verifyNoInteractions(postCommentService, publicPostQueryService, publicPostService);
        verify(notificationService).notifyReportResult(REPORTER, REPORT);
        verify(notificationService, never()).notifyCommentAdminDeleted(any(), any());
    }

    @Test
    void 이미_처리된_신고는_다시_처리하지_않는다() {
        givenAdmin();
        Report report = lockedPost();
        report.complete();

        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DISMISS, "위반 아님", null)),
                ErrorCode.REPORT_ALREADY_PROCESSED);
        verify(reportActionRepository, never()).save(any());
        verifyNoInteractions(notificationService);
    }

    @Test
    void 게시물이_수정됐거나_대상이_없어졌으면_대상_바뀜() {
        givenAdmin();
        lockedPost();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, false, UPDATED_AT)));

        // updatedAt 다름 (상세를 연 뒤 수정됨, 수정한 적 없다고 보낸 경우 포함)
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.HIDE, "광고 확인",
                UPDATED_AT.minusSeconds(1))), ErrorCode.REPORT_TARGET_CHANGED);
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DISMISS, "위반 아님", null)),
                ErrorCode.REPORT_TARGET_CHANGED);
        // 미리보기가 비어 있음 (신고 행에는 아직 ID가 있지만 지워짐)
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.empty());
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.HIDE, "광고 확인", UPDATED_AT)),
                ErrorCode.REPORT_TARGET_CHANGED);
        // 신고 행의 대상 ID가 비었는데 GONE이 아닌 결과
        Report gone = lockedComment();
        ReflectionTestUtils.setField(gone, "commentId", null);
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DELETE, "욕설 확인", null)),
                ErrorCode.REPORT_TARGET_CHANGED);
        verify(reportActionRepository, never()).save(any());
        verifyNoInteractions(notificationService);
    }

    @Test
    void D가_대상을_못_찾으면_대상_바뀜_DB_저장_실패는_처리_실패() {
        givenAdmin();
        lockedComment();
        given(postCommentService.previewForAdmin(COMMENT)).willReturn(Optional.of(commentPreview()));
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE)).given(postCommentService).deleteByAdmin(COMMENT);

        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DELETE, "욕설 확인", null)),
                ErrorCode.REPORT_TARGET_CHANGED);

        org.mockito.BDDMockito.willReturn(new AdminCommentDeletedResponse(COMMENT, POST, AUTHOR))
                .given(postCommentService).deleteByAdmin(COMMENT);
        lockedComment();
        willThrow(new DataIntegrityViolationException("FK")).given(reportActionRepository).flush();
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DELETE, "욕설 확인", null)),
                ErrorCode.REPORT_PROCESS_FAILED);

        lockedComment();
        willThrow(new PersistenceException("x")).given(reportActionRepository).flush();
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DELETE, "욕설 확인", null)),
                ErrorCode.REPORT_PROCESS_FAILED);
        verifyNoInteractions(notificationService);
    }

    @Test
    void D의_다른_업무_오류는_그대로_올린다() {
        givenAdmin();
        lockedPost();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, false, null)));
        willThrow(new BusinessException(ErrorCode.ADMIN_ONLY)).given(publicPostService).hideByAdmin(POST);

        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.HIDE, "광고 확인", null)),
                ErrorCode.ADMIN_ONLY);
    }

    @Test
    void 결과와_대상이_안_맞으면_입력_오류() {
        givenAdmin();
        lockedPost();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, false, null)));
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DELETE, "욕설 확인", null)),
                ErrorCode.INVALID_INPUT); // 게시물에 댓글 삭제
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.GONE, "이미 삭제", null)),
                ErrorCode.INVALID_INPUT); // 대상이 있는데 GONE

        lockedComment();
        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.HIDE, "광고 확인", null)),
                ErrorCode.INVALID_INPUT); // 댓글에 게시물 비공개
        verify(reportActionRepository, never()).save(any());
    }

    @Test
    void 재확인이_없으면_신고를_잠그지_않는다() {
        givenAdmin();
        willThrow(new BusinessException(ErrorCode.ADMIN_REAUTH_REQUIRED)).given(adminAccessChecker).requireRecentReauth(ADMIN);

        assertCode(() -> service.process(REPORT, new ReportProcessRequest(Decision.DISMISS, "위반 아님", null)),
                ErrorCode.ADMIN_REAUTH_REQUIRED);
        assertCode(() -> service.unhide(POST, new ReportUnhideRequest("오처리 확인")), ErrorCode.ADMIN_REAUTH_REQUIRED);
        verifyNoInteractions(reportService, publicPostQueryService, publicPostService, reportActionRepository);
    }

    // ===== ADM-02-04 해제

    @Test
    void 해제는_조치_행을_신고_없이_남기고_D_해제_뒤_작성자에게_알린다() {
        givenAdmin();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(false, true, null)));
        given(publicPostService.unhideByAdmin(POST)).willReturn(new AdminPostStateResponse(POST, 3L, AUTHOR, false, false));

        service.unhide(POST, new ReportUnhideRequest("  오처리 확인  "));

        ReportAction saved = savedAction();
        assertThat(saved.getReportId()).isNull();
        assertThat(saved.getTargetType()).isEqualTo(ReportAction.TargetType.POST);
        assertThat(saved.getPostId()).isEqualTo(POST);
        assertThat(saved.getDecision()).isEqualTo(Decision.UNHIDE);
        assertThat(saved.getReason()).isEqualTo("오처리 확인");
        InOrder order = inOrder(reportActionRepository, publicPostService, notificationService);
        order.verify(reportActionRepository).save(any());
        order.verify(publicPostService).unhideByAdmin(POST);
        order.verify(notificationService).notifyPostAdminUnhidden(AUTHOR, POST);
    }

    @Test
    void 해제할_게시물이_없거나_관리자_비공개가_아니면() {
        givenAdmin();
        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.empty());
        assertCode(() -> service.unhide(POST, new ReportUnhideRequest("오처리 확인")), ErrorCode.UNHIDE_TARGET_GONE);

        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, false, null)));
        assertCode(() -> service.unhide(POST, new ReportUnhideRequest("오처리 확인")), ErrorCode.UNHIDE_STATE_CHANGED);

        given(publicPostQueryService.previewForAdmin(POST)).willReturn(Optional.of(postPreview(true, true, null)));
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE)).given(publicPostService).unhideByAdmin(POST);
        assertCode(() -> service.unhide(POST, new ReportUnhideRequest("오처리 확인")), ErrorCode.UNHIDE_TARGET_GONE);
        verify(notificationService, never()).notifyPostAdminUnhidden(any(), anyLong());
    }

    @Test
    void 쓰기는_트랜잭션_읽기는_읽기_전용() throws Exception {
        assertThat(ReportReviewService.class.getMethod("process", Long.class, ReportProcessRequest.class)
                .getAnnotation(Transactional.class).readOnly()).isFalse();
        assertThat(ReportReviewService.class.getMethod("unhide", Long.class, ReportUnhideRequest.class)
                .getAnnotation(Transactional.class).readOnly()).isFalse();
        assertThat(ReportReviewService.class.getMethod("findDetail", Long.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
        assertThat(ReportReviewService.class.getMethod("search", Report.Status.class, Report.TargetType.class,
                Report.Reason.class, int.class).getAnnotation(Transactional.class).readOnly()).isTrue();
    }

    // ===== 도우미

    private void givenAdmin() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
    }

    private Report lockedPost() {
        return locked(Report.ofPost(POST, REPORTER, Report.Reason.SPAM, null));
    }

    private Report lockedComment() {
        return locked(Report.ofComment(COMMENT, REPORTER, Report.Reason.ABUSE, null));
    }

    private Report locked(Report report) {
        ReflectionTestUtils.setField(report, "reportId", REPORT);
        given(reportService.lockForAdmin(REPORT)).willReturn(report);
        return report;
    }

    private ReportAction savedAction() {
        ArgumentCaptor<ReportAction> captor = ArgumentCaptor.forClass(ReportAction.class);
        verify(reportActionRepository).save(captor.capture());
        return captor.getValue();
    }

    private static ReportAdminResponse postReport(Long postId, Report.Status status) {
        return new ReportAdminResponse(REPORT, Report.TargetType.POST, postId, null, REPORTER, Report.Reason.SPAM, null,
                status, REPORTED_AT);
    }

    private static PostAdminPreviewResponse postPreview(boolean isPublic, boolean adminHidden, LocalDateTime updatedAt) {
        return new PostAdminPreviewResponse(POST, "도쿄 맛집", "소개", null, AUTHOR, "가입시험_01", isPublic, adminHidden,
                updatedAt);
    }

    private static CommentAdminPreviewResponse commentPreview() {
        return new CommentAdminPreviewResponse(COMMENT, "댓글 내용", POST, "도쿄 맛집", AUTHOR, "가입시험_01",
                REPORTED_AT.minusDays(1), false);
    }

    private static ReportAction action(Long actionId, Decision decision, Long adminId, String reason) {
        ReportAction action = decision == Decision.UNHIDE
                ? ReportAction.unhide(POST, reason, adminId, REPORTED_AT.plusDays(1))
                : ReportAction.ofReport(REPORT, ReportAction.TargetType.POST, POST, null, decision, reason, adminId,
                        REPORTED_AT.plusHours(2));
        ReflectionTestUtils.setField(action, "actionId", actionId);
        return action;
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
    }
}
