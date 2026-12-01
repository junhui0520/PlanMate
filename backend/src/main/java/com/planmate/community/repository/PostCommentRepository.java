package com.planmate.community.repository;

import java.time.LocalDateTime;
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

    // PUB-02-04 내 게시글 카드의 "댓글 3"
    // TODO(A에 요청): ACC-06-03 탈퇴 처리 중(MEMBER.STATUS = WITHDRAWN, 2주 보관) 회원의 댓글은 다른 사람에게 보이지 않아야 한다.
    //   A가 탈퇴 처리 중 회원 ID 목록 함수를 만들면 그 작성자를 댓글 수에서 뺀다(MEMBER 표는 A 것이라 직접 읽지 않음).
    long countByPostId(Long postId);

    // PUB-08-02 댓글 첫 묶음
    // TODO(A에 요청): 위 댓글 수와 같이, 탈퇴 처리 중 회원의 댓글은 목록(첫 묶음·이어 받기)에서도 뺀다(ACC-06-03).
    //   2주 뒤 실제 삭제와 재가입 복원은 A의 탈퇴 절차가 한다.
    @Query("""
            select c from PostComment c
            where c.postId = :postId
            order by c.createdAt asc, c.commentId asc
            """)
    List<PostComment> findFirstPage(@Param("postId") Long postId, Limit limit);

    // PUB-08-02 댓글 이어 받기 (마지막 댓글보다 뒤)
    @Query("""
            select c from PostComment c
            where c.postId = :postId
              and (c.createdAt > :createdAt or (c.createdAt = :createdAt and c.commentId > :commentId))
            order by c.createdAt asc, c.commentId asc
            """)
    List<PostComment> findNextPage(@Param("postId") Long postId, @Param("createdAt") LocalDateTime createdAt,
            @Param("commentId") Long commentId, Limit limit);

    // PUB-08-01 같은 회원 10초에 1개: 내가 마지막으로 쓴 댓글의 작성 시각 (없으면 null)
    @Query("select max(c.createdAt) from PostComment c where c.authorId = :authorId")
    LocalDateTime findLastWrittenAt(@Param("authorId") Long authorId);

    // ACC-06-03 탈퇴 2주 뒤: 그 회원이 쓴 댓글 전부 지우기. 돌려주는 값은 지운 행 수
    //   (댓글 수는 따로 저장하지 않고 countByPostId로 세므로 함께 줄어든다. 신고·조치 행의 댓글 ID는 DB가 비운다)
    @Modifying
    @Query("delete from PostComment c where c.authorId = :authorId")
    int deleteAllByAuthorId(@Param("authorId") Long authorId);
}
