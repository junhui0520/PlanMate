package com.planmate.cs.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.cs.dto.FaqResponse;
import com.planmate.cs.service.FaqService;

import lombok.RequiredArgsConstructor;

/**
 * FAQ 목록·내용 (ADM-03-01). 약속: contracts/cs.yaml
 * 로그인 없이 가능(비회원 포함). SecurityConfig에서 GET /api/cs/faqs만 연다.
 */
@RestController
@RequiredArgsConstructor
public class FaqController {

    private final FaqService faqService;

    // ADM-03-01 공개 FAQ 전체 (FAQ ID 순)
    @GetMapping("/api/cs/faqs")
    public ApiResponse<List<FaqResponse>> getPublicFaqs() {
        return ApiResponse.ok(faqService.getPublicFaqs());
    }
}
