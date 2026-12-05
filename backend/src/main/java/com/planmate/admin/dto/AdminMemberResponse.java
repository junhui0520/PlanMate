package com.planmate.admin.dto;

import com.planmate.member.entity.Member;

import java.time.LocalDateTime;

/**
 * 관리자 회원 목록 한 줄 (ADM-01-01, Figma A-18). 이메일 칸은 없다(상세 머리에만 마스킹해서 보여 줌).
 *
 * @param provider   가입 유형 (EMAIL / KAKAO / NAVER / GOOGLE)
 * @param joinedAt   가입 시각 (MEMBER.CREATED_AT)
 * @param restricted 지금 커뮤니티 이용 제한 중인지 (종료 시각이 지나면 정상)
 */
public record AdminMemberResponse(Long memberId, String nickname, Member.Provider provider, LocalDateTime joinedAt,
                                  boolean restricted) {
}
