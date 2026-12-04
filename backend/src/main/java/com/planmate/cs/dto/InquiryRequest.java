package com.planmate.cs.dto;

import com.planmate.cs.entity.Inquiry;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * ADM-05-01 1:1 문의 등록·수정 입력값 (contracts/cs.yaml InquiryRequest).
 * 유형 필수, 제목 2~100자(한 줄), 본문 10~3,000자(줄바꿈 허용).
 * 앞뒤 공백을 지우고 제어문자를 공백으로 바꾼 뒤의 길이를 서버(InquiryService)가 한 번 더 검사한다.
 * 본문 3,000자 초과 문구는 정의서에 없어 "본문은 10자 이상 입력해 주세요."를 같이 쓴다(12/04 결정, 화면은 3,000자에서 입력을 막음).
 */
public record InquiryRequest(
        @NotNull Inquiry.Category category,
        @NotBlank(message = TITLE_LENGTH) String title,
        @NotBlank(message = BODY_LENGTH) String body) {

    public static final String TITLE_LENGTH = "제목은 2~100자로 입력해 주세요.";
    public static final String BODY_LENGTH = "본문은 10자 이상 입력해 주세요.";
}
