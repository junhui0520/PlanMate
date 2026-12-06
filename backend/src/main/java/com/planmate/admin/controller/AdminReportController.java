package com.planmate.admin.controller;

import com.planmate.admin.dto.ReportDetailResponse;
import com.planmate.admin.dto.ReportListResponse;
import com.planmate.admin.dto.ReportProcessRequest;
import com.planmate.admin.dto.ReportUnhideRequest;
import com.planmate.admin.service.ReportReviewService;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.community.entity.Report;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 신고 검토 (ADM-02-01~04). 약속: contracts/admin.yaml
 * 주소 단계(/api/admin/**)에서 관리자만 통과하고, 서비스가 DB의 관리자 역할을 다시 확인한다. 처리·해제는 본인 재확인 필요.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminReportController {

    private final ReportReviewService reportReviewService;

    // ADM-02-01 신고 목록 (접수/완료·대상 종류·사유, 접수 오래된 순 20개씩)
    @GetMapping("/reports")
    public ApiResponse<PageResponse<ReportListResponse>> list(
            @RequestParam(required = false) Report.Status status,
            @RequestParam(required = false) Report.TargetType targetType,
            @RequestParam(required = false) Report.Reason reason,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "입력값을 확인해 주세요.") int page) {
        return ApiResponse.ok(reportReviewService.search(status, targetType, reason, page));
    }

    // ADM-02-02 신고 상세·지금 내용·처리 결과
    @GetMapping("/reports/{reportId}")
    public ApiResponse<ReportDetailResponse> detail(@PathVariable Long reportId) {
        return ApiResponse.ok(reportReviewService.findDetail(reportId));
    }

    // ADM-02-03 신고 처리 (본인 재확인 5분 안). 성공하면 화면이 상세를 다시 읽는다
    @PostMapping("/reports/{reportId}/process")
    public ApiResponse<Void> process(@PathVariable Long reportId, @Valid @RequestBody ReportProcessRequest request) {
        reportReviewService.process(reportId, request);
        return ApiResponse.ok();
    }

    // ADM-02-04 게시물 관리자 비공개 해제 (본인 재확인 5분 안)
    @PostMapping("/posts/{postId}/unhide")
    public ApiResponse<Void> unhide(@PathVariable Long postId, @Valid @RequestBody ReportUnhideRequest request) {
        reportReviewService.unhide(postId, request);
        return ApiResponse.ok();
    }
}
