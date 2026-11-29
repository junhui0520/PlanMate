package com.planmate.community.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.CommentRequest;
import com.planmate.community.dto.CommentResponse;
import com.planmate.community.service.PostCommentService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 공개 댓글 요청 받기 (PUB-08). 약속: contracts/community.yaml
 * TODO(A에 요청): 댓글 목록 GET은 비회원도 봐야 한다(SecurityConfig 허용 전까지는 로그인 필요).
 */
@RestController
@RequiredArgsConstructor
public class PostCommentController {

    private final PostCommentService postCommentService;

    // PUB-08-02 댓글 목록 (오래된 순 20개씩)
    @GetMapping("/api/community/posts/{postId}/comments")
    public ApiResponse<PageResponse<CommentResponse>> getComments(
            @PathVariable Long postId,
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(postCommentService.getComments(postId, after, page));
    }

    // PUB-08-01 댓글 작성 (같은 회원 10초에 1개, 너무 빠르면 429 + Retry-After)
    @PostMapping("/api/community/posts/{postId}/comments")
    public ApiResponse<CommentResponse> write(@PathVariable Long postId, @Valid @RequestBody CommentRequest request) {
        return ApiResponse.ok(postCommentService.write(postId, request));
    }

    // PUB-08-03 본인 댓글 수정
    @PutMapping("/api/community/comments/{commentId}")
    public ApiResponse<CommentResponse> edit(@PathVariable Long commentId, @Valid @RequestBody CommentRequest request) {
        return ApiResponse.ok(postCommentService.edit(commentId, request));
    }

    // PUB-08-04 본인 댓글 삭제 (응답 data 없음)
    @DeleteMapping("/api/community/comments/{commentId}")
    public ApiResponse<Void> delete(@PathVariable Long commentId) {
        postCommentService.delete(commentId);
        return ApiResponse.ok();
    }
}
