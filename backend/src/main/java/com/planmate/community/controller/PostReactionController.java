package com.planmate.community.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.BookmarkResponse;
import com.planmate.community.dto.LikeResponse;
import com.planmate.community.dto.MyBookmarkResponse;
import com.planmate.community.service.PostBookmarkService;
import com.planmate.community.service.PostLikeService;

import lombok.RequiredArgsConstructor;

/**
 * 좋아요·북마크 요청 받기 (PUB-05·06). 약속: contracts/community.yaml
 * PUT은 "이미 있으면 그대로 성공", DELETE는 "없으면 그대로 성공"이다.
 */
@RestController
@RequiredArgsConstructor
public class PostReactionController {

    private final PostLikeService postLikeService;
    private final PostBookmarkService postBookmarkService;

    // PUB-05-01 좋아요
    @PutMapping("/api/community/posts/{postId}/like")
    public ApiResponse<LikeResponse> like(@PathVariable Long postId) {
        return ApiResponse.ok(postLikeService.like(postId));
    }

    // PUB-05-02 좋아요 취소
    @DeleteMapping("/api/community/posts/{postId}/like")
    public ApiResponse<LikeResponse> unlike(@PathVariable Long postId) {
        return ApiResponse.ok(postLikeService.unlike(postId));
    }

    // PUB-06-01 북마크 저장
    @PutMapping("/api/community/posts/{postId}/bookmark")
    public ApiResponse<BookmarkResponse> bookmark(@PathVariable Long postId) {
        return ApiResponse.ok(postBookmarkService.bookmark(postId));
    }

    // PUB-06-01 북마크 해제
    @DeleteMapping("/api/community/posts/{postId}/bookmark")
    public ApiResponse<BookmarkResponse> unbookmark(@PathVariable Long postId) {
        return ApiResponse.ok(postBookmarkService.unbookmark(postId));
    }

    // PUB-06-02 내 북마크 (20개씩)
    @GetMapping("/api/community/bookmarks")
    public ApiResponse<PageResponse<MyBookmarkResponse>> getMyBookmarks(
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(postBookmarkService.getMyBookmarks(after, page));
    }
}
