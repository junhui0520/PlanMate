package com.planmate.participant.dto;

/**
 * 초대 참여 결과 (COL-02-02). 화면은 tripId 여행 화면으로 간다.
 *
 * @param tripId 여행 ID
 * @param joined 이번에 새로 참여했으면 true, 이미 참여 중이었으면 false(역할 그대로, 새 행 없음)
 */
public record InviteJoinResponse(Long tripId, boolean joined) {
}
