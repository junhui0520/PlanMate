package com.planmate.community.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.planmate.community.entity.PostComment;

/**
 * POST_COMMENT (댓글) 넣기·꺼내기 (PUB-08).
 * 목록(PUB-08-02): 작성 시각 오래된 순, 같으면 COMMENT_ID 작은 순 (IX_POST_COMMENT_POST). 마지막 댓글 다음부터 이어 받는다.
 */
public interface PostCommentRepository extends JpaRepository<PostComment, Long> {

    // ACC-06-03 탈퇴 처리 중(2주 보관) 회원의 댓글은 다른 사람에게 보이지 않는다: 목록·댓글 수에서 뺀다.
    //   hidden = A의 탈퇴 처리 중 회원 ID(CommunityNicknames.withdrawnIdsForQuery, 비어 있으면 없는 ID -1 하나).
    //   작성자가 비어 있는 댓글(회원 행이 지워진 뒤)은 NOT IN에서 빠지지 않게 따로 남긴다.
    //   2주 뒤 실제 삭제(deleteAllByAuthorId)와 재가입 복원은 A의 탈퇴 절차가 한다.

    // PUB-02-04 내 게시글 카드의 "댓글 3"·PUB-08-02 댓글 수
    @Query("""
            select count(c) from PostComment c
            where c.postId = :postId and (c.authorId is null or c.authorId not in :hidden)
            """)
    long countShown(@Param("postId") Long postId, @Param("hidden") Collection<Long> hidden);

    // PUB-08-02 댓글 첫 묶음
    @Query("""
            select c from PostComment c
            where c.postId = :postId and (c.authorId is null or c.authorId not in :hidden)
            order by c.createdAt asc, c.commentId asc
            """)
    List<PostComment> findFirstPage(@Param("postId") Long postId, @Param("hidden") Collection<Long> hidden, Limit limit);

    // PUB-08-02 댓글 이어 받기 (마지막 댓글보다 뒤)
    @Query("""
            select c from PostComment c
            where c.postId = :postId and (c.authorId is null or c.authorId not in :hidden)
              and (c.createdAt > :createdAt or (c.createdAt = :createdAt and c.commentId > :commentId))
            order by c.createdAt asc, c.commentId asc
            """)
    List<PostComment> findNextPage(@Param("postId") Long postId, @Param("hidden") Collection<Long> hidden,
            @Param("createdAt") LocalDateTime createdAt, @Param("commentId") Long commentId, Limit limit);

    // PUB-08-01 같은 회원 10초에 1개: 내가 마지막으로 쓴 댓글의 작성 시각 (없으면 null)
    @Query("select max(c.createdAt) from PostComment c where c.authorId = :authorId")
    LocalDateTime findLastWrittenAt(@Param("authorId") Long authorId);

    // ACC-06-03 탈퇴 2주 뒤: 그 회원이 쓴 댓글 전부 지우기. 돌려주는 값은 지운 행 수
    //   (댓글 수는 따로 저장하지 않고 countByPostId로 세므로 함께 줄어든다. 신고·조치 행의 댓글 ID는 DB가 비운다)
    @Modifying
    @Query("delete from PostComment c where c.authorId = :authorId")
    int deleteAllByAuthorId(@Param("authorId") Long authorId);
}
