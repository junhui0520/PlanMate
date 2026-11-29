package com.planmate.community.controller;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.community.dto.ReportRequest;
import com.planmate.community.dto.ReportResponse;
import com.planmate.community.service.ReportService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 신고 접수 요청 받기 (PUB-09-01). 약속: contracts/community.yaml
 * 관리자 신고 목록·처리(ADM-02)는 A의 관리자 주소다.
 */
@RestController
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;

    // PUB-09-01 게시물 신고
    @PostMapping("/api/community/posts/{postId}/reports")
    public ApiResponse<ReportResponse> reportPost(@PathVariable Long postId, @Valid @RequestBody ReportRequest request) {
        return ApiResponse.ok(reportService.reportPost(postId, request));
    }

    // PUB-09-01 댓글 신고
    @PostMapping("/api/community/comments/{commentId}/reports")
    public ApiResponse<ReportResponse> reportComment(@PathVariable Long commentId, @Valid @RequestBody ReportRequest request) {
        return ApiResponse.ok(reportService.reportComment(commentId, request));
    }
}
