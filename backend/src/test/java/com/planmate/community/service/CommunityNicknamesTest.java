package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.planmate.member.service.MemberService;

/**
 * 커뮤니티 작성자 닉네임 (ACC-05-01)·탈퇴 처리 중 회원 (ACC-06-03). A의 MemberService는 가짜(Mock).
 */
class CommunityNicknamesTest {

    private MemberService members;
    private CommunityNicknames nicknames;

    @BeforeEach
    void setUp() {
        members = mock(MemberService.class);
        nicknames = new CommunityNicknames(members);
    }

    @Test
    void 정상_회원은_닉네임_아니면_탈퇴한_회원() {
        when(members.findNickname(1L)).thenReturn(Optional.of("여행자"));
        when(members.findNickname(2L)).thenReturn(Optional.empty()); // 탈퇴 처리 중·없는 회원

        assertEquals("여행자", nicknames.nameOf(1L));
        assertEquals("탈퇴한 회원", nicknames.nameOf(2L));
    }

    @Test
    void 여러_명은_한_번에_읽고_없거나_작성자가_비면_탈퇴한_회원() {
        when(members.findNicknames(List.of(1L, 2L))).thenReturn(Map.of(1L, "여행자"));

        Map<Long, String> names = nicknames.namesOf(List.of(1L, 2L));

        assertEquals("여행자", CommunityNicknames.nameIn(names, 1L));
        assertEquals("탈퇴한 회원", CommunityNicknames.nameIn(names, 2L));
        assertEquals("탈퇴한 회원", CommunityNicknames.nameIn(names, null)); // 회원 행이 지워져 작성자가 빈 경우
    }

    @Test
    void 탈퇴_처리_중_회원이_없으면_없는_ID_하나를_넣어_NOT_IN이_비지_않게() {
        when(members.findWithdrawnMemberIds()).thenReturn(Set.of());
        assertEquals(Set.of(-1L), nicknames.withdrawnIdsForQuery());

        when(members.findWithdrawnMemberIds()).thenReturn(Set.of(42L));
        assertEquals(Set.of(42L), nicknames.withdrawnIdsForQuery());
    }
}
