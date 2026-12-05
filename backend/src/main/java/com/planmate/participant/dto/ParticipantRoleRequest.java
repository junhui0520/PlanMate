package com.planmate.participant.dto;

import com.planmate.participant.entity.TripMember;
import jakarta.validation.constraints.NotNull;

/**
 * COL-03-02 역할 변경 요청. EDITOR 또는 VIEWER (OWNER는 서버가 ROLE_OWNER_VIA_TRANSFER로 거부).
 * 없는 값(예: "ADMIN")은 본문을 읽지 못해 INVALID_INPUT.
 */
public record ParticipantRoleRequest(
        @NotNull(message = "입력값을 확인해 주세요.")
        TripMember.Role role
) {
}
