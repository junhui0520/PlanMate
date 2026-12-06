package com.planmate.admin.dto;

import com.planmate.admin.entity.MemberRestriction;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.member.entity.Member;
import com.planmate.participant.entity.TripMember;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 관리자 회원 상세 (ADM-01-01·04, Figma A-19). 비밀번호 해시·외부 토큰·집 주소·개인 출발 정보는 담지 않는다.
 *
 * @param maskedEmail 마스킹한 이메일 ("ji***@gmail.com"), 이메일이 없으면(소셜 회원) null → 화면 "-"
 * @param restriction 지금 커뮤니티 이용 제한 상태
 * @param actions     조치 이력 (최신순)
 * @param trips       지금 참여 관계가 있는 여행(활성·휴지통, 비공개 포함)
 */
public record AdminMemberDetailResponse(Long memberId, String nickname, Member.Provider provider, String maskedEmail,
                                        LocalDateTime joinedAt, Restriction restriction, List<ActionLogResponse> actions,
                                        List<Trip> trips) {

    /** 지금 제한 중이면 current에 그 제한의 사유·기간, 정상이면 restricted=false·current=null */
    public record Restriction(boolean restricted, Current current) {
    }

    /** 지금 적용 중인 이용 제한 (종료 시각이 없으면 endsAt=null). restrictionId는 [제한 해제](ADM-01-03)에 쓴다 */
    public record Current(Long restrictionId, MemberRestriction.Reason reasonCode, LocalDateTime startsAt,
                          LocalDateTime endsAt) {
    }

    /**
     * 여행 한 줄. status = ACTIVE(활성) / TRASHED(휴지통).
     * shareStatus = PUBLIC(공개) / PRIVATE·NONE(비공개) / ADMIN_HIDDEN(관리자 비공개)
     */
    public record Trip(Long tripId, String title, TripMember.Role role, String status,
                       PostShareStatusResponse.Status shareStatus, LocalDate startDate, LocalDate endDate) {
    }
}
