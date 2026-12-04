package com.planmate.cs.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.cs.dto.FaqRequest;
import com.planmate.cs.dto.FaqResponse;
import com.planmate.cs.service.FaqService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * FAQ 등록·수정·공개·비공개 (ADM-04-01). 약속: contracts/cs.yaml
 * 주소 단계(SecurityConfig /api/admin/**)와 서비스(AdminAccessChecker.requireAdmin)에서 관리자를 두 번 확인한다.
 * 삭제 주소는 없다(비공개로만 내림).
 */
@RestController
@RequiredArgsConstructor
public class AdminFaqController {

    private final FaqService faqService;

    // ADM-04-01 관리자 목록 (공개·비공개 모두)
    @GetMapping("/api/admin/faqs")
    public ApiResponse<List<FaqResponse>> getAll() {
        return ApiResponse.ok(faqService.getAllForAdmin());
    }

    // ADM-04-01 수정 화면에 채울 FAQ 하나
    @GetMapping("/api/admin/faqs/{faqId}")
    public ApiResponse<FaqResponse> getOne(@PathVariable Long faqId) {
        return ApiResponse.ok(faqService.getForAdmin(faqId));
    }

    // ADM-04-01 등록 [+] → [저장]
    @PostMapping("/api/admin/faqs")
    public ApiResponse<FaqResponse> create(@Valid @RequestBody FaqRequest request) {
        return ApiResponse.ok(faqService.create(request));
    }

    // ADM-04-01 수정 [저장]
    @PutMapping("/api/admin/faqs/{faqId}")
    public ApiResponse<FaqResponse> update(@PathVariable Long faqId, @Valid @RequestBody FaqRequest request) {
        return ApiResponse.ok(faqService.update(faqId, request));
    }

    // ADM-04-01 목록에서 공개 여부만 바꾸기
    @PatchMapping("/api/admin/faqs/{faqId}/public")
    public ApiResponse<FaqResponse> changePublic(@PathVariable Long faqId,
            @Valid @RequestBody FaqRequest.PublicChange request) {
        return ApiResponse.ok(faqService.changePublic(faqId, request));
    }
}
