package com.planmate.cs.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.cs.dto.InquiryAnswerRequest;
import com.planmate.cs.dto.InquiryResponse;
import com.planmate.cs.entity.Inquiry;
import com.planmate.cs.service.InquiryService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 1:1 문의 관리·답변 (ADM-06-01, ADM-06-02). 약속: contracts/cs.yaml
 * 주소 단계(SecurityConfig /api/admin/**)와 서비스(AdminAccessChecker.requireAdmin)에서 관리자를 두 번 확인한다.
 */
@RestController
@RequiredArgsConstructor
public class AdminInquiryController {

    private final InquiryService inquiryService;

    // ADM-06-01 문의 목록 (기본 접수, 오래된 순 10개씩, 상태·유형 필터)
    @GetMapping("/api/admin/inquiries")
    public ApiResponse<PageResponse<InquiryResponse.AdminSummary>> getList(
            @RequestParam(required = false) InquiryService.StatusFilter status,
            @RequestParam(required = false) Inquiry.Category category,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(inquiryService.getForAdmin(status, category, page));
    }

    // ADM-06-02 문의 상세 (답변 입력 화면)
    @GetMapping("/api/admin/inquiries/{inquiryId}")
    public ApiResponse<InquiryResponse.AdminDetail> getOne(@PathVariable Long inquiryId) {
        return ApiResponse.ok(inquiryService.getOneForAdmin(inquiryId));
    }

    // ADM-06-02 답변 등록·수정 (문의당 1개, 있으면 덮어씀)
    @PutMapping("/api/admin/inquiries/{inquiryId}/answer")
    public ApiResponse<InquiryResponse.AdminDetail> answer(@PathVariable Long inquiryId,
            @Valid @RequestBody InquiryAnswerRequest req) {
        return ApiResponse.ok(inquiryService.answer(inquiryId, req));
    }
}
