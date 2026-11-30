package com.planmate.auth.dto;

import com.planmate.member.entity.Member;

/**
 * 로그인한 회원 요약 (ACC-02-01 로그인 결과, GET /api/auth/me, ACC-03-01·02 소셜 로그인 결과).
 * systemRole은 "USER" 또는 "ADMIN". 화면은 관리자 메뉴 표시에만 쓰고, 실제 권한 판정은 서버가 한다(ACC-07-03).
 * provider는 MEMBER.PROVIDER 이름(EMAIL / KAKAO / NAVER / GOOGLE).
 * 화면은 비밀번호 변경 폼·소셜 안내 분기(ACC-04-01)와 가입 방식 표시에만 쓰고, 서버는 다시 검사한다.
 */
public record LoginResponse(Long memberId, String nickname, String systemRole, String provider) {

    public static LoginResponse from(Member member) {
        return new LoginResponse(member.getMemberId(), member.getNickname(), member.getSystemRole().name(),
                member.getProvider().name());
    }
}
