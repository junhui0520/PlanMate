package com.planmate.community.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * PUB-02-05 공개용 제목·소개·사진 수정값 (contracts/community.yaml PostUpdateRequest). 규칙은 게시(PUB-01-01)와 같다.
 * imageUrl은 고친 뒤의 사진 전체 값: 그대로면 지금 주소, 바꾸면 새로 올린 주소, 지우면 null (12/04).
 */
public record PostUpdateRequest(
        @NotBlank(message = "공개용 제목을 입력해 주세요.") String title, // 1~40자
        String intro, // 0~100자, 줄바꿈 가능
        String imageUrl) { // 대표 사진 주소, 없으면 null

    /** 사진 없음으로 수정 */
    public PostUpdateRequest(String title, String intro) {
        this(title, intro, null);
    }
}
