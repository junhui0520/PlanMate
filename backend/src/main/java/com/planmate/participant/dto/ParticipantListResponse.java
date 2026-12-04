package com.planmate.participant.dto;

import com.planmate.participant.entity.TripMember;

import java.util.List;

/**
 * 여행 참여자 목록 (COL-03-01). 이메일·집 주소·제재 사유는 주지 않는다.
 *
 * @param count        참여자 수 ("참여자 4명")
 * @param participants 소유자 → 편집 → 조회, 같은 역할 안에서는 참여 순
 */
public record ParticipantListResponse(int count, List<Item> participants) {

    /**
     * 참여자 한 명.
     *
     * @param displayName 보여 줄 이름. 목록에 같은 닉네임이 있을 때만 참여 순 번호를 붙인다("지은 (2)")
     * @param me          로그인 회원 본인이면 true (화면이 "나" 표시)
     */
    public record Item(Long memberId, String nickname, String displayName, TripMember.Role role, boolean me) {
    }
}
