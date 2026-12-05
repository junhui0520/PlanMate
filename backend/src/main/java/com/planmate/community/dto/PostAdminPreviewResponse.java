package com.planmate.community.dto;

import java.time.LocalDateTime;

/**
 * ADM-02-02 신고 상세에서 보는 게시물 지금 내용 (공개·비공개·관리자 비공개와 관계없이).
 * 신고 당시 내용을 따로 저장하지 않으므로 지금 내용이다(당시와 같다고 단정하지 않음, 정의서 ADM-02-02).
 */
public record PostAdminPreviewResponse(
        Long postId,
        String title, // 공개용 제목
        String intro, // 소개 (없으면 null)
        String imageUrl, // 대표 사진 주소 (없으면 null)
        Long authorId, // 작성자 (탈퇴했으면 null)
        String authorNickname, // 탈퇴(처리 중 포함)면 "탈퇴한 회원"
        boolean isPublic, // 소유자가 정한 공개 여부
        boolean adminHidden, // 관리자 비공개
        LocalDateTime updatedAt) { // 제목·소개·사진 수정 시각 (없으면 null)
}
