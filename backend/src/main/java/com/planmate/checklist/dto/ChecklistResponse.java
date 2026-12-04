package com.planmate.checklist.dto;

import java.util.List;

import com.planmate.participant.entity.TripMember;

/**
 * SUP-02-01·04 체크리스트 탭 전체 (공동 + 참여자별 개인). 추가·수정·삭제·체크 뒤에도 이 모양 그대로 돌려준다.
 * 정렬: 안 끝난 항목(항목 ID 순) -> 완료 항목(항목 ID 순)
 */
public record ChecklistResponse(
        Long tripId,
        Long myMemberId,
        TripMember.Role myRole,
        boolean canEdit, // 소유자·편집 참여자면 true (조회 참여자는 공동·내 개인 모두 보기만)
        Shared shared,
        List<Personal> personal) { // 지금 참여자마다 한 칸, 내 칸이 맨 앞

    /** 공동 체크리스트 카드. 카드 오른쪽 위 "doneCount / totalCount" */
    public record Shared(int doneCount, int totalCount, int memberCount, List<SharedItem> items) {
    }

    /**
     * 공동 항목 한 줄: 내용 · "checkedCount/memberCount" · 내 체크박스.
     * memberCount = 지금 소유자·편집 참여자 수, checkedCount = 그중 체크 여부 Y인 사람 수, completed = 모두 체크
     */
    public record SharedItem(Long itemId, String content, int checkedCount, int memberCount, boolean checkedByMe,
                             boolean completed) {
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
