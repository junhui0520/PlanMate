package com.planmate.member.dto;

import com.planmate.auth.dto.SignupRequest;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Locale;

/**
 * 닉네임·프로필 사진 수정값 (ACC-05-01). 약속: contracts/member.yaml PATCH /api/members/me/profile
 * 둘 다 선택이고 보낸 값만 바꾼다(둘 다 없으면 서비스가 INVALID_INPUT).
 * - nickname: 가입과 같은 규칙(A-F02), trim하지 않는다. 필드 오류 이름 nickname·nicknameAllowed
 * - profileImageUrl: POST /api/images(category profile)로 받은 주소. 실제 파일 확인은 서비스(ImageStorage.exists). 필드 오류 이름 profileImageUrl
 */
public record ProfileUpdateRequest(
        // null이면 바꾸지 않는다(@Pattern은 null을 통과시킨다)
        @Pattern(regexp = SignupRequest.NICKNAME_PATTERN, message = SignupRequest.NICKNAME_MESSAGE)
        String nickname,

        // MEMBER.PROFILE_IMAGE_URL 500자
        @Size(max = PROFILE_IMAGE_URL_MAX_LENGTH, message = SignupRequest.INVALID_INPUT_MESSAGE)
        String profileImageUrl
) {

    /** MEMBER.PROFILE_IMAGE_URL 칸 길이 */
    public static final int PROFILE_IMAGE_URL_MAX_LENGTH = 500;

    /** 닉네임 예약어 차단 (A-F02, 영문 대소문자 무시). null은 통과. 필드 오류 이름: nicknameAllowed */
    @AssertTrue(message = SignupRequest.NICKNAME_RESERVED_MESSAGE)
    public boolean isNicknameAllowed() {
        return nickname == null || !SignupRequest.RESERVED_NICKNAMES.contains(nickname.toLowerCase(Locale.ROOT));
    }

    /** 바꿀 값이 하나도 없는지 (둘 다 null) */
    public boolean hasNothingToChange() {
        return nickname == null && profileImageUrl == null;
    }
}
