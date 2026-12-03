package com.planmate.common.file;

/** 사진 올리기 결과 (contracts/image.yaml). imageUrl을 각 기능의 저장 요청(게시·프로필 수정 등)에 그대로 넣는다 */
public record ImageUploadResponse(String imageUrl) {
}
