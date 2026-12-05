package com.planmate.community.dto;

import java.time.LocalDateTime;

/**
 * ADM-02-02 신고 상세에서 보는 댓글 지금 내용. 신고된 댓글은 숨기지 않고 관리자가 바로 삭제한다(PUB-09-02).
 * 댓글에는 수정 시각 칸이 없어 작성 시각과 수정 여부를 준다(DB설계서 v9 POST_COMMENT).
 */
public record CommentAdminPreviewResponse(
        Long commentId,
        String content,
        Long postId, // 댓글이 달린 게시물
        String postTitle, // 그 게시물의 공개용 제목 (게시물을 못 읽으면 null)
        Long authorId, // 작성자 (탈퇴했으면 null)
        String authorNickname, // 탈퇴(처리 중 포함)면 "탈퇴한 회원"
        LocalDateTime createdAt, // 작성 시각
        boolean edited) { // 수정됨 (IS_EDITED)
}
