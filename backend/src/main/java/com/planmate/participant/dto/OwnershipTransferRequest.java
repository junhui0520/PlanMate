package com.planmate.participant.dto;

import jakarta.validation.constraints.NotNull;

/**
 * COL-05-01 소유권 이전 요청 입력값. 대상은 지금 편집 참여자의 회원 ID(참여자 목록의 memberId).
 */
public record OwnershipTransferRequest(
        @NotNull(message = "입력값을 확인해 주세요.")
        Long targetMemberId
) {
}
