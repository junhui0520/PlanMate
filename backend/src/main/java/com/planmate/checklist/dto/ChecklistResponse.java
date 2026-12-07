package com.planmate.checklist.dto;

import java.util.List;

import com.planmate.participant.entity.TripMember;

/**
 * SUP-02-01·04 체크리스트 탭 전체 (공동 + 참여자별 개인). 추가·수정·삭제·체크 뒤에도 이 모양 그대로 돌려준다.
 * 정렬: 항목 ID 순(넣은 순서). 완료해도 자리를 옮기지 않는다(12/07 D 결정)
 */
public record ChecklistResponse(
        Long tripId,
        Long myMemberId,
        TripMember.Role myRole,
        boolean canEdit, // 공동 항목을 바꿀 수 있는지: 소유자·편집 참여자면 true (내 개인 칸은 조회 참여자도 바꿀 수 있음, SUP-02-04)
        Shared shared,
        List<Personal> personal) { // 지금 참여자마다 한 칸, 내 칸이 맨 앞

    /** 공동 체크리스트 카드. 카드 오른쪽 위 "doneCount / totalCount" */
    public record Shared(int doneCount, int totalCount, int memberCount, List<SharedItem> items) {
    }

    /**
     * 공동 항목 한 줄: 내용 · "checkedCount/memberCount" · 내 체크박스.
     * memberCount = 지금 소유자·편집 참여자 수, checkedCount = 그중 체크 여부 Y인 사람 수, completed = 모두 체크
     * unchecked = 소유자·편집 참여자 중 아직 체크하지 않은 사람 (참여자 목록 순서, 탈퇴 처리 중 회원 제외, 완료면 빈 목록)
     */
    public record SharedItem(Long itemId, String content, int checkedCount, int memberCount, boolean checkedByMe,
                             boolean completed, List<Member> unchecked) {
    }

    /** SUP-02-01 공동 항목의 "아직: 지은, 민수" 한 사람 */
    public record Member(Long memberId, String nickname) {
    }

    /** 참여자 한 명의 개인 체크리스트 칸: 닉네임 + "완료 doneCount/totalCount" */
    public record Personal(Long memberId, String nickname, boolean me, int doneCount, int totalCount,
                           List<PersonalItem> items) {
    }

    public record PersonalItem(Long itemId, String content, boolean completed) {
    }

    /** B 메인 화면(TRP-02-03) "체크리스트 done/total 완료" (공동 항목만) */
    public record Progress(int done, int total) {
    }
}
