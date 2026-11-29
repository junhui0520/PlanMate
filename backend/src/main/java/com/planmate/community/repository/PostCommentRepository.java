package com.planmate.community.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.planmate.community.entity.PostComment;

/**
 * POST_COMMENT (댓글) 넣기·꺼내기 (PUB-08).
 * 지금은 댓글 수만 센다. 목록·쓰기는 댓글 PR(PUB-08)에서 더한다.
 */
public interface PostCommentRepository extends JpaRepository<PostComment, Long> {

    // PUB-02-04 내 게시글 카드의 "댓글 3"
    long countByPostId(Long postId);
}
