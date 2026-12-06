package com.planmate.community.service;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.community.dto.ReportAdminResponse;
import com.planmate.community.dto.ReportRequest;
import com.planmate.community.dto.ReportResponse;
import com.planmate.community.entity.PostComment;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.entity.Report;
import com.planmate.community.repository.PostCommentRepository;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.community.repository.ReportRepository;

import lombok.RequiredArgsConstructor;

/**
 * 신고 접수·관리자 검토로 전달 (PUB-09). 저장(상태 '접수')하면 A의 관리자 신고 목록(ADM-02)에 나온다.
 * 신고 수만으로 자동 숨김 없음(숨김은 관리자 판단). 1:1 문의와 따로 둔다.
 * 권한: 로그인한 정상 회원(이용 제한 회원 불가). 내 게시물·내 댓글은 신고할 수 없다(화면은 버튼 숨김).
 * 관리자 쪽(ADM-02)은 A가 화면·권한·알림·처리 이력을 맡고, D는 목록(findForAdmin)·처리 직전 잠금(lockForAdmin)만 준다.
 */
@Service
@RequiredArgsConstructor
public class ReportService {

    static final int DETAIL_MAX = 300; // PUB-09-01 기타 상세 내용 1~300자
    static final int ADMIN_PAGE_SIZE = 20; // ADM-02-01 접수 오래된 순 20개씩

    private final ReportRepository reportRepository;
    private final PublicPostRepository publicPostRepository;
    private final PostCommentRepository postCommentRepository;
    private final AccountStatusChecker accountStatusChecker;
    private final PublicPostQueryService publicPostQueryService;

    /**
     * PUB-09-01 게시물 신고. 공개 게시물만(비공개·관리자 숨김·원래 여행 휴지통·없는 게시물이면 "이미 삭제되었거나 볼 수 없는 내용이에요.").
     * 처리 전(접수 상태)에 같은 게시물을 다시 신고하면 "이미 접수된 신고예요." 관리자가 기각(처리 완료)한 뒤에는 다시 할 수 있다.
     * 게시물 행을 잠가 같은 신고가 동시에 와도 1건만 남는다.
     */
    @Transactional
    public ReportResponse reportPost(Long postId, ReportRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        String detail = checkDetail(req);
        PublicPost post = lockVisiblePost(postId);
        if (memberId.equals(post.getAuthorId())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 내 게시물 (화면은 [신고] 숨김)
        }
        if (reportRepository.existsByReporterIdAndPostIdAndStatus(memberId, postId, Report.Status.RECEIVED)) {
            throw new BusinessException(ErrorCode.REPORT_DUPLICATE);
        }
        Report saved = reportRepository.save(Report.ofPost(postId, memberId, req.reason(), detail));
        return new ReportResponse(saved.getReportId());
    }

    /**
     * PUB-09-01 댓글 신고. 공개 게시물의 댓글만, 규칙은 게시물 신고와 같다.
     * 신고된 댓글은 숨기지 않고 관리자가 바로 삭제한다(PUB-09-02, PostCommentService.deleteByAdmin).
     */
    @Transactional
    public ReportResponse reportComment(Long commentId, ReportRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        String detail = checkDetail(req);
        PostComment comment = postCommentRepository.findById(commentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        lockVisiblePost(comment.getPostId()); // 댓글이 달린 게시물이 지금 보여야 하고, 동시 신고는 차례로
        if (memberId.equals(comment.getAuthorId())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT); // 내 댓글 (화면은 [신고] 숨김)
        }
        if (reportRepository.existsByReporterIdAndCommentIdAndStatus(memberId, commentId, Report.Status.RECEIVED)) {
            throw new BusinessException(ErrorCode.REPORT_DUPLICATE);
        }
        Report saved = reportRepository.save(Report.ofComment(commentId, memberId, req.reason(), detail));
        return new ReportResponse(saved.getReportId());
    }

    // ===== A의 관리자 신고 관리(ADM-02)가 부르는 함수. 권한 검사(AdminAccessChecker)와 알림은 A가 한다 =====

    /**
     * ADM-02-01 관리자 신고 목록: 접수 오래된 순 20개씩(같은 시각이면 신고 ID 순).
     * status가 비면 접수(RECEIVED), targetType·reason이 비면 전체. page는 0부터, 비었거나 음수면 0.
     */
    @Transactional(readOnly = true)
    public PageResponse<ReportAdminResponse> findForAdmin(Report.Status status, Report.TargetType targetType,
            Report.Reason reason, Integer page) {
        int p = page == null || page < 0 ? 0 : page;
        Page<Report> result = reportRepository.findForAdmin(status == null ? Report.Status.RECEIVED : status,
                targetType, reason, PageRequest.of(p, ADMIN_PAGE_SIZE));
        return PageResponse.from(result, ReportAdminResponse::from);
    }

    /**
     * ADM-02-02 관리자 신고 상세 한 건 (A ADM-02-02가 부름). 잠그지 않고 읽기만 한다.
     * 권한 검사 없음(A가 AdminAccessChecker로 한다). 없으면 빈 값.
     */
    @Transactional(readOnly = true)
    public Optional<ReportAdminResponse> findOneForAdmin(Long reportId) {
        return reportRepository.findById(reportId).map(ReportAdminResponse::from);
    }

    /**
     * ADM-02-03 처리 직전 신고 행 잠금. 부르는 쪽 트랜잭션이 끝날 때까지 다른 처리가 기다린다.
     * 없으면 "이미 삭제되었거나 볼 수 없는 내용이에요."(RESOURCE_NOT_ACCESSIBLE). 처리 완료로 바꾸기는 Report.complete().
     */
    @Transactional
    public Report lockForAdmin(Long reportId) {
        return reportRepository.findByIdForUpdate(reportId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    // 공개 게시물을 잠가서 가져온다. 없거나 볼 수 없으면 "이미 삭제되었거나 볼 수 없는 내용이에요."
    private PublicPost lockVisiblePost(Long postId) {
        return publicPostRepository.findByIdForUpdate(postId)
                .filter(publicPostQueryService::isVisible)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    /**
     * PUB-09-01 상세 내용: 기타면 필수 1~300자(이모지 1글자), 줄바꿈만 허용하고 다른 제어문자는 공백 1칸, 앞뒤 공백 제거.
     * 기타가 아니면 저장하지 않는다(null). 사유가 없거나 기타인데 비었거나 300자를 넘으면 INVALID_INPUT(화면에서 막는 값).
     */
    static String checkDetail(ReportRequest req) {
        if (req.reason() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (req.reason() != Report.Reason.ETC) {
            return null;
        }
        String detail = req.detail() == null ? "" : req.detail().replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cc}&&[^\\n]]+", " ")
                .strip();
        if (detail.isEmpty() || detail.codePointCount(0, detail.length()) > DETAIL_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return detail;
    }
}
