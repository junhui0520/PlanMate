package com.planmate.auth.dto;

/** 소셜 로그인 시작 결과 (ACC-03-01). 화면이 이 제공자 인증 주소로 직접 이동한다 */
public record OAuthStartResponse(String authorizationUrl) {

    // 주소에 state가 들어 있어 로그에 남기지 않는다
    @Override
    public String toString() {
        return "OAuthStartResponse[authorizationUrl=***]";
    }
}
