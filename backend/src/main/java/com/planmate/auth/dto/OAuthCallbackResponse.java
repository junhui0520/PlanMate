package com.planmate.auth.dto;

/**
 * 소셜 인증 복귀·최초 가입 결과 (ACC-03-01·02).
 * - LOGGED_IN: 로그인 완료. member는 이메일 로그인과 같은 모양, returnTo는 허용된 주소 또는 null
 * - SIGNUP_REQUIRED: 처음 온 소셜 이용자 또는 탈퇴 처리 중 회원. member·returnTo는 null, 화면은 최초 가입 화면으로 간다
 * - restored: 최초 가입 완료가 탈퇴 후 2주 안 재가입이라 탈퇴 전 회원·여행을 복원했으면 true(A-U02). 그 밖에는 false
 */
public record OAuthCallbackResponse(Result result, LoginResponse member, String returnTo, boolean restored) {

    public enum Result { LOGGED_IN, SIGNUP_REQUIRED }

    public static OAuthCallbackResponse loggedIn(LoginResponse member, String returnTo) {
        return loggedIn(member, returnTo, false);
    }

    public static OAuthCallbackResponse loggedIn(LoginResponse member, String returnTo, boolean restored) {
        return new OAuthCallbackResponse(Result.LOGGED_IN, member, returnTo, restored);
    }

    public static OAuthCallbackResponse signupRequired() {
        return new OAuthCallbackResponse(Result.SIGNUP_REQUIRED, null, null, false);
    }
}
