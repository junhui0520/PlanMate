package com.planmate.community.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.planmate.member.service.MemberService;

import lombok.RequiredArgsConstructor;

/**
 * 커뮤니티 작성자 닉네임 (PUB-03-01 목록 카드·PUB-04-01 상세·PUB-08-02 댓글). A의 MemberService로 읽는다(ACC-05-01).
 * 정상 회원이 아니면(탈퇴 처리 중·회원 행이 지워져 작성자가 비어 있음) "탈퇴한 회원"으로 보여 준다(ACC-06-03).
 * 탈퇴 처리 중 회원 ID 목록(A findWithdrawnMemberIds)도 여기서 읽는다(댓글 목록·댓글 수에서 뺄 때).
 */
@Component
@RequiredArgsConstructor
public class CommunityNicknames {

    /** 정상 회원이 아닌 작성자 표시 (ACC-06-03) */
    public static final String WITHDRAWN = "탈퇴한 회원";

    /**
     * NOT IN 조건에 쓸 "없는 회원 ID". 탈퇴 처리 중 회원이 없으면 빈 목록 대신 이 값 하나를 넣는다
     * (빈 NOT IN ()은 Oracle에서 오류라서). 회원 ID는 시퀀스라 1부터라 겹치지 않는다.
     */
    static final Long NO_MEMBER = -1L;

    private final MemberService memberService; // A

    /** 한 명 (상세·댓글 한 개) */
    public String nameOf(Long memberId) {
        return memberService.findNickname(memberId).orElse(WITHDRAWN);
    }

    /** 여러 명 (목록). 돌려받은 Map에 없는 ID는 nameIn으로 "탈퇴한 회원" */
    public Map<Long, String> namesOf(Collection<Long> memberIds) {
        return new HashMap<>(memberService.findNicknames(memberIds));
    }

    /** namesOf 결과에서 한 명 (없으면·작성자가 비어 있으면 "탈퇴한 회원") */
    public static String nameIn(Map<Long, String> names, Long memberId) {
        String name = memberId == null ? null : names.get(memberId);
        return name == null ? WITHDRAWN : name;
    }

    /** ACC-06-03 탈퇴 처리 중 회원 ID. 비어 있으면 NO_MEMBER 하나 (NOT IN 조건에 바로 넣는 값) */
    public Set<Long> withdrawnIdsForQuery() {
        Set<Long> ids = memberService.findWithdrawnMemberIds();
        return ids.isEmpty() ? Set.of(NO_MEMBER) : ids;
    }
}
