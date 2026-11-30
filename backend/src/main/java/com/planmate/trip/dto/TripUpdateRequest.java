package com.planmate.trip.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * TRP-03-01 여행 정보 수정 입력 - 제목·인원 (contracts/trip.yaml TripUpdateRequest).
 * 규칙은 여행 만들기(TripCreateRequest)와 같다. 기간은 TRP-03-03(TripPeriodChangeRequest)으로 따로 바꾼다.
 */
public record TripUpdateRequest(

        // 제목: 앞뒤 공백 제거 후 1~50자(이모지 1자), 공백만 불가 (TripCreateRequest와 같음)
        @NotBlank(message = "여행 제목을 입력해 주세요.")
        @Pattern(regexp = "^\\s*(?s:.{1,50}?)\\s*$", message = "입력값을 확인해 주세요.")
        String title,

        // 여행 인원: 정수 1~20 (참여자 수와 별개)
        @NotNull(message = "여행 인원은 1~20 사이의 정수로 입력해 주세요.")
        @Min(value = 1, message = "여행 인원은 1~20 사이의 정수로 입력해 주세요.")
        @Max(value = 20, message = "여행 인원은 1~20 사이의 정수로 입력해 주세요.")
        Integer peopleCount
) {
}
