package com.planmate.auth.dto;

/**
 * 소셜 인증 복귀·최초 가입 결과 (ACC-03-01·02).
 * - LOGGED_IN: 로그인 완료. member는 이메일 로그인과 같은 모양, returnTo는 허용된 주소 또는 null
 * - SIGNUP_REQUIRED: 처음 온 소셜 이용자. member·returnTo는 null, 화면은 최초 가입 화면으로 간다
 */
public record OAuthCallbackResponse(Result result, LoginResponse member, String returnTo) {

    public enum Result { LOGGED_IN, SIGNUP_REQUIRED }

    public static OAuthCallbackResponse loggedIn(LoginResponse member, String returnTo) {
        return new OAuthCallbackResponse(Result.LOGGED_IN, member, returnTo);
    }

    public static OAuthCallbackResponse signupRequired() {
        return new OAuthCallbackResponse(Result.SIGNUP_REQUIRED, null, null);
    }
}
