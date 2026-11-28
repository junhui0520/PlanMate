package com.planmate.community.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostListResponse;
import com.planmate.community.dto.PostSearchRequest;
import com.planmate.community.service.PublicPostQueryService;

import lombok.RequiredArgsConstructor;

/**
 * 공개 목록·검색·정렬·상세 요청 받기 (PUB-03·04). 약속: contracts/community.yaml
 * 규칙 검사는 서비스가 한다.
 * TODO(A에 요청): 목록·상세 GET은 비회원도 봐야 한다(SecurityConfig 허용 전까지는 로그인 필요).
 */
@RestController
@RequiredArgsConstructor
public class PublicPostController {

    private final PublicPostQueryService publicPostQueryService;

    // PUB-03-01·02·03 공개 여행 목록·검색·정렬 (10개씩, 마지막 카드 기준 이어 받기)
    @GetMapping("/api/community/posts")
    public ApiResponse<PageResponse<PostListResponse>> getPublicPosts(
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long cityId,
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(publicPostQueryService.getPublicPosts(new PostSearchRequest(sort, q, cityId, days, after, page)));
    }

    // PUB-04-01·03 공개 여행 상세
    @GetMapping("/api/community/posts/{postId}")
    public ApiResponse<PostDetailResponse> getPublicPostDetail(@PathVariable Long postId) {
        return ApiResponse.ok(publicPostQueryService.getPublicPostDetail(postId));
    }
}
