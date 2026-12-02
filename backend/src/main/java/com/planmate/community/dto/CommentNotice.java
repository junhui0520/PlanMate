package com.planmate.community.dto;

/**
 * 알림함의 새 댓글 알림 한 줄에 쓸 값 (PUB-08-05, A 알림함이 PostCommentService.findCommentNotices로 읽음).
 * 화면 문구 "'{공개용 제목}'에 새 댓글: {앞 30자}..."는 A가 이 값으로 만든다.
 *
 * @param postId      댓글이 달린 게시물 ID (알림을 누르면 이동할 곳)
 * @param publicTitle 공개용 제목. 게시물이 지금 볼 수 없으면(비공개·관리자 비공개·원래 여행 휴지통) null
 * @param preview     댓글 원문 앞 30자(이모지 1글자). 게시물을 볼 수 없거나 댓글을 보여 줄 수 없으면(탈퇴 처리 중 회원 댓글) null
 * @param truncated   원문이 30자를 넘어 잘랐으면 true ("..." 붙임). preview가 null이면 false
 */
public record CommentNotice(Long postId, String publicTitle, String preview, boolean truncated) {
}
