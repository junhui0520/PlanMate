package com.planmate.community.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * PUB-01-03 게시 입력값 (contracts/community.yaml PostCreateRequest). 미리보기한 공개 정보.
 * 글자 수(이모지 1글자)·제어문자는 PublicPostService가 검사·정리한다.
 * 사진(선택, 최대 1장): POST /api/images(category=post)로 먼저 올리고 받은 주소를 imageUrl에 넣는다(12/04).
 */
public record PostCreateRequest(
        String requestKey, // 같은 요청 두 번 처리 방지 (1~64자, UUID 권장)
        @NotBlank(message = "공개용 제목을 입력해 주세요.") String title, // 1~40자
        String intro, // 0~100자, 줄바꿈 가능
        String imageUrl) { // 대표 사진 주소 ("/api/images/post/..."), 없으면 null

    /** 사진 없이 게시 */
    public PostCreateRequest(String requestKey, String title, String intro) {
        this(requestKey, title, intro, null);
    }
}
