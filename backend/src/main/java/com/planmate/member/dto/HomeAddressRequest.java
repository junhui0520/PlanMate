package com.planmate.member.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 집 주소 입력값 (ACC-05-02 내 정보, ACC-01-04 이메일 가입·ACC-03-02 소셜 가입에서도 같이 쓴다).
 * 집 주소는 필수(팀 회의 결정): 우편번호·기본 주소는 꼭 있어야 하고, 나머지 주소는 선택.
 * 우편번호·기본 주소는 화면이 주소 검색으로 채운 값이고, 서버도 같은 규칙을 다시 검사한다.
 * 주소는 개인 정보라 로그에 남기지 않는다(toString은 값을 가린다).
 */
public record HomeAddressRequest(
        // 비었으면 필수 문구 하나만 나오게, 형식 검사는 빈 값을 통과시킨다
        @NotBlank(message = HOME_ADDRESS_REQUIRED_MESSAGE)
        @Pattern(regexp = ZIP_CODE_OR_BLANK_PATTERN, message = INVALID_INPUT_MESSAGE)
        String zipCode,

        @NotBlank(message = HOME_ADDRESS_REQUIRED_MESSAGE)
        @Size(max = ADDRESS_MAX_LENGTH, message = INVALID_INPUT_MESSAGE)
        String address,

        @Size(max = ADDRESS_DETAIL_MAX_LENGTH, message = INVALID_INPUT_MESSAGE)
        String addressDetail
) {

    /** ACC-05-02 집 주소가 비었을 때 (Figma에 문구가 없어 사용자 확정, 12/4) */
    public static final String HOME_ADDRESS_REQUIRED_MESSAGE = "집 주소를 입력해 주세요.";
    public static final String INVALID_INPUT_MESSAGE = "입력값을 확인해 주세요.";
    /** 기본 주소 최대 길이 (MEMBER.ADDRESS VARCHAR2(300 CHAR)) */
    public static final int ADDRESS_MAX_LENGTH = 300;
    /** 나머지 주소 최대 길이 (MEMBER.ADDRESS_DETAIL VARCHAR2(200 CHAR)) */
    public static final int ADDRESS_DETAIL_MAX_LENGTH = 200;
    // 빈 값(@NotBlank가 잡음) 또는 우편번호 5자리 숫자 (카카오 우편번호 서비스, MEMBER.ZIP_CODE VARCHAR2(5))
    private static final String ZIP_CODE_OR_BLANK_PATTERN = "^(|[0-9]{5})$";

    /** 앞뒤 공백을 지우고, 나머지 주소가 비면 null로 저장한다 */
    public HomeAddressRequest {
        zipCode = zipCode == null ? null : zipCode.strip();
        address = address == null ? null : address.strip();
        addressDetail = addressDetail == null || addressDetail.isBlank() ? null : addressDetail.strip();
    }

    // 주소를 로그에 남기지 않는다
    @Override
    public String toString() {
        return "HomeAddressRequest[***]";
    }
}
