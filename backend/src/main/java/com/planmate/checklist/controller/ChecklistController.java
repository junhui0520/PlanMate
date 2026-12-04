package com.planmate.checklist.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.checklist.dto.ChecklistItemRequest;
import com.planmate.checklist.dto.ChecklistResponse;
import com.planmate.checklist.service.ChecklistService;
import com.planmate.common.response.ApiResponse;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 체크리스트 요청 받기 (SUP-02-01~04). 약속: contracts/checklist.yaml
 * 로그인·여행 참여자·역할 검사와 규칙 검사는 서비스가 한다. 바꾼 뒤에는 체크리스트 탭 전체를 돌려준다.
 */
@RestController
@RequestMapping("/api/trips/{tripId}/checklist")
@RequiredArgsConstructor
public class ChecklistController {

    private final ChecklistService checklistService;

    // SUP-02-01·04 공동 + 참여자별 개인 체크리스트
    @GetMapping
    public ApiResponse<ChecklistResponse> getChecklist(@PathVariable Long tripId) {
        return ApiResponse.ok(checklistService.getChecklist(tripId));
    }

    // SUP-02-02 공동 항목 추가
    @PostMapping("/shared")
    public ApiResponse<ChecklistResponse> addShared(@PathVariable Long tripId, @RequestBody ChecklistItemRequest req) {
        return ApiResponse.ok(checklistService.addShared(tripId, req));
    }

    // SUP-02-04 내 개인 항목 추가
    @PostMapping("/personal")
    public ApiResponse<ChecklistResponse> addPersonal(@PathVariable Long tripId, @RequestBody ChecklistItemRequest req) {
        return ApiResponse.ok(checklistService.addPersonal(tripId, req));
    }

    // SUP-02-02·04 내용 수정
    @PutMapping("/items/{itemId}")
    public ApiResponse<ChecklistResponse> updateContent(@PathVariable Long tripId, @PathVariable Long itemId,
            @RequestBody ChecklistItemRequest req) {
        return ApiResponse.ok(checklistService.updateContent(tripId, itemId, req));
    }

    // SUP-02-02·04 삭제
    @DeleteMapping("/items/{itemId}")
    public ApiResponse<ChecklistResponse> delete(@PathVariable Long tripId, @PathVariable Long itemId) {
        return ApiResponse.ok(checklistService.delete(tripId, itemId));
    }

    // SUP-02-03 공동 항목 내 체크 켜기·끄기
    @PutMapping("/items/{itemId}/check")
    public ApiResponse<ChecklistResponse> checkShared(@PathVariable Long tripId, @PathVariable Long itemId,
            @Valid @RequestBody ChecklistItemRequest.Check req) {
        return ApiResponse.ok(checklistService.checkShared(tripId, itemId, req.checked()));
    }

    // SUP-02-04 내 개인 항목 체크 켜기·끄기
    @PutMapping("/items/{itemId}/complete")
    public ApiResponse<ChecklistResponse> completePersonal(@PathVariable Long tripId, @PathVariable Long itemId,
            @Valid @RequestBody ChecklistItemRequest.Check req) {
        return ApiResponse.ok(checklistService.completePersonal(tripId, itemId, req.checked()));
    }
}
