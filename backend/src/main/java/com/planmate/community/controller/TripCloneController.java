package com.planmate.community.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.community.dto.CloneCheckResponse;
import com.planmate.community.dto.CloneRequest;
import com.planmate.community.dto.CloneResponse;
import com.planmate.community.service.TripCloneService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 내 여행으로 복제 요청 받기 (PUB-07). 약속: contracts/community.yaml
 */
@RestController
@RequiredArgsConstructor
public class TripCloneController {

    private final TripCloneService tripCloneService;

    // PUB-07-01 복제 창 열기 ("내 여행 n/3")
    @GetMapping("/api/community/posts/{postId}/clone-check")
    public ApiResponse<CloneCheckResponse> checkClonable(@PathVariable Long postId) {
        return ApiResponse.ok(tripCloneService.checkClonable(postId));
    }

    // PUB-07-02 복제 실행
    @PostMapping("/api/community/posts/{postId}/clone")
    public ApiResponse<CloneResponse> cloneToMyTrip(@PathVariable Long postId, @Valid @RequestBody CloneRequest request) {
        return ApiResponse.ok(tripCloneService.cloneToMyTrip(postId, request));
    }
}
