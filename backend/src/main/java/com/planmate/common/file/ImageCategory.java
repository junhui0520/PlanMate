package com.planmate.common.file;

import java.util.Arrays;
import java.util.Optional;

/**
 * 사진 종류 = 저장 폴더 이름 (12/04 팀 결정). 주소 /api/images/{folder}/{파일 이름}
 * - POST: 커뮤니티 게시글 대표 사진 (PUBLIC_POST.POST_IMAGE_URL, D)
 * - PROFILE: 프로필 사진 (MEMBER.PROFILE_IMAGE_URL, A가 ACC-05-01에서 씀)
 */
public enum ImageCategory {
    POST("post"),
    PROFILE("profile");

    private final String folder;

    ImageCategory(String folder) {
        this.folder = folder;
    }

    public String folder() {
        return folder;
    }

    /** 주소·요청의 "post" / "profile" → 종류 (대소문자 무시). 없으면 empty */
    public static Optional<ImageCategory> fromFolder(String value) {
        if (value == null) return Optional.empty();
        return Arrays.stream(values()).filter(c -> c.folder.equalsIgnoreCase(value.trim())).findFirst();
    }
}
