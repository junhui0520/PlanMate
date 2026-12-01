package com.planmate.participant.dto;

import com.planmate.participant.entity.TripMember;

/**
 * 참여자 한 명 (COL-03-01 참여자 목록, D 경비 카드 주인·B 여행 정보).
 * '나' 표시는 화면이 로그인 회원 ID와 비교한다(COL-03-01).
 */
public record ParticipantResponse(Long memberId, String nickname, TripMember.Role role) {
}
