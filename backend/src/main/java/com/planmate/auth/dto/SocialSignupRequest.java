package com.planmate.auth.dto;

import com.planmate.member.dto.HomeAddressRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.Locale;

/**
 * 소셜 최초 가입 입력값 (ACC-03-02). 닉네임 규칙은 이메일 가입과 같다(A-F02, SignupRequest 상수 사용).
 * 서비스 비밀번호·이메일은 받지 않는다. 필수 확인은 따로 저장하지 않는다.
 * 집 주소는 필수(팀 회의 결정, ACC-05-02 규칙과 같음). 필드 오류 이름: homeAddress, homeAddress.zipCode 등
 */
public record SocialSignupRequest(
        // 빈 값이면 "사용할 닉네임을 입력해 주세요." 하나만 나오게, 형식 검사는 빈 값을 통과시킨다
        @NotBlank(message = NICKNAME_REQUIRED_MESSAGE)
        @Pattern(regexp = NICKNAME_OR_BLANK_PATTERN, message = SignupRequest.NICKNAME_MESSAGE)
        String nickname,

        @NotNull(message = SignupRequest.INVALID_INPUT_MESSAGE)
        @AssertTrue(message = SignupRequest.INVALID_INPUT_MESSAGE)
        Boolean requiredAgreed,

        // ACC-05-02 집 주소 (우편번호·기본 주소 필수, 나머지 주소 선택)
        @NotNull(message = HomeAddressRequest.HOME_ADDRESS_REQUIRED_MESSAGE)
        @Valid
        HomeAddressRequest homeAddress
) {

    /** ACC-03-02 예외 문구 */
    public static final String NICKNAME_REQUIRED_MESSAGE = "사용할 닉네임을 입력해 주세요.";
    // 공백만 있는 값(@NotBlank가 잡음) 또는 A-F02 닉네임
    private static final String NICKNAME_OR_BLANK_PATTERN = "^\\p{javaWhitespace}*$|" + SignupRequest.NICKNAME_PATTERN;

    /** 닉네임 예약어 차단 (A-F02). null은 다른 규칙이 잡는다. 필드 오류 이름: nicknameAllowed */
    @AssertTrue(message = SignupRequest.NICKNAME_RESERVED_MESSAGE)
    public boolean isNicknameAllowed() {
        return nickname == null || !SignupRequest.RESERVED_NICKNAMES.contains(nickname.toLowerCase(Locale.ROOT));
    }
}
