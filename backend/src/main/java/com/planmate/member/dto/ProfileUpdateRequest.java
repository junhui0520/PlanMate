package com.planmate.member.dto;

import com.planmate.auth.dto.SignupRequest;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;

import java.util.Locale;

/**
 * 닉네임 수정값 (ACC-05-01). 약속: contracts/member.yaml PATCH /api/members/me/profile
 * 닉네임이 없으면 서비스가 INVALID_INPUT. 프로필 사진은 PUT /api/members/me/profile-image(multipart)로 옮겼다(12/07).
 * 예전 profileImageUrl 칸을 보내도 읽지 않는다(그 칸만 보내면 닉네임이 없어 INVALID_INPUT).
 * - nickname: 가입과 같은 규칙(A-F02), trim하지 않는다. 필드 오류 이름 nickname·nicknameAllowed
 */
public record ProfileUpdateRequest(
        // null이면 서비스가 INVALID_INPUT(@Pattern은 null을 통과시킨다)
        @Pattern(regexp = SignupRequest.NICKNAME_PATTERN, message = SignupRequest.NICKNAME_MESSAGE)
        String nickname
) {

    /** 닉네임 예약어 차단 (A-F02, 영문 대소문자 무시). null은 통과. 필드 오류 이름: nicknameAllowed */
    @AssertTrue(message = SignupRequest.NICKNAME_RESERVED_MESSAGE)
    public boolean isNicknameAllowed() {
        return nickname == null || !SignupRequest.RESERVED_NICKNAMES.contains(nickname.toLowerCase(Locale.ROOT));
    }

    /** 바꿀 값이 없는지 (닉네임 null) */
    public boolean hasNothingToChange() {
        return nickname == null;
    }
}
