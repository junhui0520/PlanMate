package com.planmate.community.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * PUB-01-03 게시 입력값 (contracts/community.yaml PostCreateRequest). 미리보기한 공개 정보.
 * multipart/form-data 글 칸으로 받는다. 사진 파일(선택, 최대 1장)은 같은 요청의 image 칸 (12/06 조장 결정).
 * 글자 수(이모지 1글자)·제어문자는 PublicPostService가 검사·정리한다.
 */
public record PostCreateRequest(
        String requestKey, // 같은 요청 두 번 처리 방지 (1~64자, UUID 권장)
        @NotBlank(message = "공개용 제목을 입력해 주세요.") String title, // 1~40자
        String intro, // 0~100자, 줄바꿈 가능
        PostImageAction imageAction) { // 사진 처리. 다시 공개할 때 KEEP이면 예전 사진 그대로
}
