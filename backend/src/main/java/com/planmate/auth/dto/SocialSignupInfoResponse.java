package com.planmate.auth.dto;

/**
 * 소셜 최초 가입 대기 정보 (ACC-03-02). provider는 "KAKAO" / "NAVER" / "GOOGLE".
 * suggestedNickname은 제공자 닉네임(없으면 null). 서비스 닉네임 규칙 밖일 수 있어 화면이 수정을 요청한다.
 * 제공자 회원 ID는 내보내지 않는다.
 */
public record SocialSignupInfoResponse(String provider, String suggestedNickname) {
}
