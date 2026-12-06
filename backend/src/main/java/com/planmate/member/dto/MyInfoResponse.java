package com.planmate.member.dto;

import com.planmate.member.entity.Member;

/**
 * 내 정보 (ACC-05-01). 약속: contracts/member.yaml GET /api/members/me
 * - provider: EMAIL / KAKAO / NAVER / GOOGLE (화면이 가입 방식 아이콘을 고른다)
 * - email: 이메일 가입 회원만 MEMBER.EMAIL_NORMALIZED, 소셜 회원은 null(소셜 회원 이메일 표시 없음, 11/16 결정)
 * - profileImageUrl: 서버가 채우는 사진 주소 "/api/members/me/profile-image?v=..."(12/07 DB 저장). 없으면 null(화면은 기본 사람 아이콘)
 */
public record MyInfoResponse(String nickname, String profileImageUrl, String provider, String email) {

    public static MyInfoResponse from(Member member) {
        String email = member.getProvider() == Member.Provider.EMAIL ? member.getEmailNormalized() : null;
        return new MyInfoResponse(member.getNickname(), member.getProfileImageUrl(), member.getProvider().name(), email);
    }

    // 이메일을 로그에 남기지 않는다
    @Override
    public String toString() {
        return "MyInfoResponse[nickname=" + nickname + ", provider=" + provider + ", profileImageUrl=***, email=***]";
    }
}
