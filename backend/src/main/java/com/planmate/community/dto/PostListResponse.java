package com.planmate.community.dto;

import java.time.LocalDateTime;

import com.planmate.community.entity.PublicPost;

/**
 * PUB-03-01 공개 목록 카드 한 개 (contracts/community.yaml PostListResponse).
 * 카드: 사진 / 제목 / "도쿄 · 3일" / "여행자 · 좋아요 12 · 수정 10.28"
 */
public record PostListResponse(
        Long postId,
        String title,
        String imageUrl, // null이면 화면이 기본 배경
        String cityName,
        Integer days,
        String authorNickname,
        Integer likeCount,
        LocalDateTime publishedAt,
        LocalDateTime updatedAt) { // 고친 적 없으면 null

    /**
     * cityName·days는 원래 여행에서 서비스가 읽어 넘긴다(B findBasicInfo, 못 읽으면 null → 화면은 그 값만 빼고 표시).
     * TODO(A에 요청): authorNickname은 MemberService 닉네임 조회가 생기면 채운다. 그때까지는 null.
     */
    public static PostListResponse from(PublicPost post, String cityName, Integer days) {
        return new PostListResponse(post.getPostId(), post.getPostTitle(), post.getPostImageUrl(),
                cityName, days, null, post.getLikeCount(), post.getPublishedAt(), post.getUpdatedAt());
    }
}
