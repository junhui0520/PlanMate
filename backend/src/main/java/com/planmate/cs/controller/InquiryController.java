package com.planmate.cs.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.cs.dto.InquiryRequest;
import com.planmate.cs.dto.InquiryResponse;
import com.planmate.cs.service.InquiryService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 1:1 문의 회원 쪽 (ADM-05-01 등록·수정·삭제, ADM-05-02 내 문의 내역). 약속: contracts/cs.yaml
 * 로그인 필요(이용 제한 회원도 가능). 관리자 답변(ADM-06)은 여기 없다.
 */
@RestController
@RequestMapping("/api/cs/inquiries")
@RequiredArgsConstructor
public class InquiryController {

    private final InquiryService inquiryService;

    // ADM-05-01 문의 등록
    @PostMapping
    public ApiResponse<InquiryResponse> create(@Valid @RequestBody InquiryRequest req) {
        return ApiResponse.ok(inquiryService.create(req));
    }

    // ADM-05-02 내 문의 목록 (최신순 10개씩)
    @GetMapping
    public ApiResponse<PageResponse<InquiryResponse.Summary>> getMyInquiries(
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(inquiryService.getMyInquiries(page));
    }

    // ADM-05-02 문의 상세·답변 보기
    @GetMapping("/{inquiryId}")
    public ApiResponse<InquiryResponse> getMyInquiry(@PathVariable Long inquiryId) {
        return ApiResponse.ok(inquiryService.getMyInquiry(inquiryId));
    }

    // ADM-05-01 문의 수정 (답변 전에만)
    @PutMapping("/{inquiryId}")
    public ApiResponse<InquiryResponse> update(@PathVariable Long inquiryId, @Valid @RequestBody InquiryRequest req) {
        return ApiResponse.ok(inquiryService.update(inquiryId, req));
    }

    // ADM-05-01 문의 삭제 (답변 전에만)
    @DeleteMapping("/{inquiryId}")
    public ApiResponse<Void> delete(@PathVariable Long inquiryId) {
        inquiryService.delete(inquiryId);
        return ApiResponse.ok();
    }
}
