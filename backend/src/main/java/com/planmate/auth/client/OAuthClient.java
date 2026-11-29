package com.planmate.auth.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.entity.Member.Provider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 카카오·네이버·구글 인증 서버 호출 (ACC-03-01). 인가 주소 만들기 → 토큰 교환 → 사용자 정보 조회.
 * - 콜백 주소: {planmate.frontend-url}/oauth/callback/{kakao|naver|google} (각 제공자 콘솔에 등록된 값)
 * - 동의 항목은 닉네임(선택)만. 이메일은 받지도 쓰지도 않는다.
 * - 제공자 토큰은 저장하지 않고 사용자 정보 조회 뒤 버린다(D7).
 * - OIDC ID 토큰 검증은 하지 않고 사용자 정보 API만 쓴다.
 * 클라이언트 시크릿·토큰·인가 코드·state·제공자 회원 ID는 로그·예외 메시지에 남기지 않는다.
 * 로그에는 제공자 이름과 실패 종류만 남긴다.
 */
@Slf4j
@Component
public class OAuthClient {

    static final String KAKAO_AUTHORIZE_URL = "https://kauth.kakao.com/oauth/authorize";
    static final String KAKAO_TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    static final String KAKAO_USER_URL = "https://kapi.kakao.com/v2/user/me";
    static final String NAVER_AUTHORIZE_URL = "https://nid.naver.com/oauth2.0/authorize";
    static final String NAVER_TOKEN_URL = "https://nid.naver.com/oauth2.0/token";
    static final String NAVER_USER_URL = "https://openapi.naver.com/v1/nid/me";
    static final String GOOGLE_AUTHORIZE_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    static final String GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
    static final String GOOGLE_USER_URL = "https://openidconnect.googleapis.com/v1/userinfo";
    static final String GOOGLE_SCOPE = "openid profile";
    static final String CALLBACK_PATH = "/oauth/callback/";

    /** 제공자 닉네임 최대 길이(제안값으로만 쓰고, 가입 닉네임은 A-F02로 다시 받는다) */
    static final int NICKNAME_MAX_LENGTH = 100;
    /** MEMBER.PROVIDER_USER_ID VARCHAR2(100) */
    static final int PROVIDER_USER_ID_MAX_LENGTH = 100;
    private static final String NAVER_RESULT_SUCCESS = "00";

    private final RestClient restClient;
    private final String frontendUrl;
    private final Map<Provider, Credentials> credentials;

    /** 스프링이 쓰는 생성자. 키가 없는 컴퓨터에서도 서버가 켜지게 기본값은 빈 값(그 제공자만 실패) */
    @Autowired
    public OAuthClient(@Value("${planmate.frontend-url}") String frontendUrl,
                       @Value("${planmate.oauth.kakao.client-id:}") String kakaoClientId,
                       @Value("${planmate.oauth.kakao.client-secret:}") String kakaoClientSecret,
                       @Value("${planmate.oauth.naver.client-id:}") String naverClientId,
                       @Value("${planmate.oauth.naver.client-secret:}") String naverClientSecret,
                       @Value("${planmate.oauth.google.client-id:}") String googleClientId,
                       @Value("${planmate.oauth.google.client-secret:}") String googleClientSecret) {
        this(defaultRestClientBuilder(), frontendUrl, Map.of(
                Provider.KAKAO, new Credentials(kakaoClientId, kakaoClientSecret),
                Provider.NAVER, new Credentials(naverClientId, naverClientSecret),
                Provider.GOOGLE, new Credentials(googleClientId, googleClientSecret)));
    }

    /** 테스트용 (MockRestServiceServer.bindTo(builder)로 묶은 builder를 받는다) */
    OAuthClient(RestClient.Builder restClientBuilder, String frontendUrl, Map<Provider, Credentials> credentials) {
        this.restClient = restClientBuilder.build();
        this.frontendUrl = stripTrailingSlash(frontendUrl);
        this.credentials = new EnumMap<>(Provider.class);
        this.credentials.putAll(credentials);
    }

    // KoreaEximClient와 같은 방식: 연결 5초·읽기 10초. 리다이렉트는 따라가지 않는다(JDK 기본값 NEVER)
    private static RestClient.Builder defaultRestClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requestFactory);
    }

    /** 제공자별 로그인 실패 오류 (D6) */
    public static ErrorCode loginFailedCode(Provider provider) {
        return switch (provider) {
            case KAKAO -> ErrorCode.KAKAO_LOGIN_FAILED;
            case NAVER -> ErrorCode.NAVER_LOGIN_FAILED;
            case GOOGLE -> ErrorCode.GOOGLE_LOGIN_FAILED;
            case EMAIL -> throw new IllegalArgumentException("소셜 제공자가 아님");
        };
    }

    /** 이 제공자의 client-id·client-secret이 모두 있는지 (세 제공자 모두 시크릿을 쓴다) */
    public boolean isConfigured(Provider provider) {
        Credentials value = credentials.get(provider);
        return value != null && value.isPresent();
    }

    /**
     * 제공자 인증 화면 주소 (ACC-03-01 2). 파라미터는 UriComponentsBuilder로 인코딩한다.
     * 카카오·네이버는 scope를 보내지 않는다(동의 항목은 콘솔 설정). 구글은 "openid profile".
     */
    public String buildAuthorizationUrl(Provider provider, String state) {
        Credentials value = requireConfigured(provider);
        Map<String, String> variables = new HashMap<>();
        variables.put("clientId", value.clientId());
        variables.put("redirectUri", redirectUri(provider));
        variables.put("state", state);
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(authorizeUrl(provider))
                .queryParam("response_type", "code")
                .queryParam("client_id", "{clientId}")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("state", "{state}");
        if (provider == Provider.GOOGLE) {
            builder.queryParam("scope", "{scope}");
            variables.put("scope", GOOGLE_SCOPE);
        }
        // 변수로 넣은 값은 엄격하게 인코딩된다(redirect_uri의 ':'·'/', scope의 공백 포함)
        return builder.encode().buildAndExpand(variables).toUriString();
    }

    /**
     * 인가 코드로 토큰 교환 → 사용자 정보 조회 (ACC-03-01 4). 토큰은 이 메서드 안에서만 쓰고 버린다.
     * 4xx·5xx·연결 실패·응답에 ID 없음은 모두 그 제공자의 *_LOGIN_FAILED.
     */
    public OAuthProfile fetchProfile(Provider provider, String code, String state) {
        Credentials value = requireConfigured(provider);
        String accessToken = exchangeToken(provider, value, code, state);
        return switch (provider) {
            case KAKAO -> kakaoProfile(accessToken);
            case NAVER -> naverProfile(accessToken);
            case GOOGLE -> googleProfile(accessToken);
            case EMAIL -> throw new IllegalArgumentException("소셜 제공자가 아님");
        };
    }

    private String exchangeToken(Provider provider, Credentials value, String code, String state) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", value.clientId());
        form.add("client_secret", value.clientSecret());
        form.add("code", code);
        if (provider == Provider.NAVER) {
            form.add("state", state); // 네이버는 발급 때 state 필수, redirect_uri는 받지 않음
        } else {
            form.add("redirect_uri", redirectUri(provider)); // 카카오·구글은 인가 요청과 같은 값 필수
        }

        TokenResponse token;
        try {
            token = restClient.post()
                    .uri(tokenUrl(provider))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (RestClientException e) {
            throw failure(provider, "TOKEN_" + reason(e));
        }
        // 네이버는 오류도 200 + error 칸으로 올 수 있어 access_token 유무로 판정
        if (token == null || isBlank(token.accessToken())) {
            throw failure(provider, "TOKEN_MISSING");
        }
        return token.accessToken();
    }

    // 카카오: id(숫자) → 문자열, kakao_account.profile.nickname (동의 안 하면 없음)
    private OAuthProfile kakaoProfile(String accessToken) {
        KakaoUser user = getUser(Provider.KAKAO, KAKAO_USER_URL, accessToken, KakaoUser.class);
        String nickname = user.kakaoAccount() == null || user.kakaoAccount().profile() == null
                ? null : user.kakaoAccount().profile().nickname();
        return profile(Provider.KAKAO, user.id() == null ? null : String.valueOf(user.id()), nickname);
    }

    // 네이버: resultcode "00"이면 성공, response.id·response.nickname
    private OAuthProfile naverProfile(String accessToken) {
        NaverUser user = getUser(Provider.NAVER, NAVER_USER_URL, accessToken, NaverUser.class);
        if (!NAVER_RESULT_SUCCESS.equals(user.resultCode()) || user.response() == null) {
            throw failure(Provider.NAVER, "PROFILE_RESULT");
        }
        return profile(Provider.NAVER, user.response().id(), user.response().nickname());
    }

    // 구글: sub, name (profile 범위여도 없을 수 있음)
    private OAuthProfile googleProfile(String accessToken) {
        GoogleUser user = getUser(Provider.GOOGLE, GOOGLE_USER_URL, accessToken, GoogleUser.class);
        return profile(Provider.GOOGLE, user.sub(), user.name());
    }

    private <T> T getUser(Provider provider, String url, String accessToken, Class<T> type) {
        T user;
        try {
            user = restClient.get()
                    .uri(url)
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(type);
        } catch (RestClientException e) {
            throw failure(provider, "PROFILE_" + reason(e));
        }
        if (user == null) {
            throw failure(provider, "PROFILE_EMPTY");
        }
        return user;
    }

    private OAuthProfile profile(Provider provider, String providerUserId, String nickname) {
        if (isBlank(providerUserId)) {
            throw failure(provider, "PROFILE_NO_ID");
        }
        if (providerUserId.length() > PROVIDER_USER_ID_MAX_LENGTH) {
            throw failure(provider, "PROFILE_ID_TOO_LONG");
        }
        return new OAuthProfile(providerUserId, normalizeNickname(nickname));
    }

    /** 제공자 닉네임: 앞뒤 공백 제거, 100자(코드 포인트) 이하로 자르기, 비면 null */
    static String normalizeNickname(String nickname) {
        if (nickname == null) {
            return null;
        }
        String value = nickname.strip();
        if (value.isEmpty()) {
            return null;
        }
        if (value.codePointCount(0, value.length()) > NICKNAME_MAX_LENGTH) {
            value = value.substring(0, value.offsetByCodePoints(0, NICKNAME_MAX_LENGTH));
        }
        return value;
    }

    // 실패 종류만 기록하고 원래 예외는 붙이지 않는다(RestClient 예외 메시지에 주소·코드·응답 본문이 들어갈 수 있음)
    private static BusinessException failure(Provider provider, String reason) {
        log.warn("소셜 로그인 실패: provider={}, reason={}", provider, reason);
        return new BusinessException(loginFailedCode(provider));
    }

    private static String reason(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return "HTTP_" + response.getStatusCode().value();
        }
        if (e instanceof ResourceAccessException) {
            return "CONNECTION";
        }
        return "UNREADABLE";
    }

    private Credentials requireConfigured(Provider provider) {
        if (!isConfigured(provider)) {
            throw failure(provider, "NOT_CONFIGURED");
        }
        return credentials.get(provider);
    }

    private String redirectUri(Provider provider) {
        return frontendUrl + CALLBACK_PATH + provider.name().toLowerCase(Locale.ROOT);
    }

    private static String authorizeUrl(Provider provider) {
        return switch (provider) {
            case KAKAO -> KAKAO_AUTHORIZE_URL;
            case NAVER -> NAVER_AUTHORIZE_URL;
            case GOOGLE -> GOOGLE_AUTHORIZE_URL;
            case EMAIL -> throw new IllegalArgumentException("소셜 제공자가 아님");
        };
    }

    private static String tokenUrl(Provider provider) {
        return switch (provider) {
            case KAKAO -> KAKAO_TOKEN_URL;
            case NAVER -> NAVER_TOKEN_URL;
            case GOOGLE -> GOOGLE_TOKEN_URL;
            case EMAIL -> throw new IllegalArgumentException("소셜 제공자가 아님");
        };
    }

    private static String stripTrailingSlash(String url) {
        String value = url == null ? "" : url.strip();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 제공자 앱 키. 값은 toString에 남기지 않는다 */
    record Credentials(String clientId, String clientSecret) {

        boolean isPresent() {
            return !isBlank(clientId) && !isBlank(clientSecret);
        }

        @Override
        public String toString() {
            return "Credentials[clientId=***, clientSecret=***]";
        }
    }

    /** 제공자 사용자 정보 (providerUserId는 문자열, nickname은 없으면 null). 제공자 회원 ID는 로그에 남기지 않는다 */
    public record OAuthProfile(String providerUserId, String nickname) {

        @Override
        public String toString() {
            return "OAuthProfile[providerUserId=***, nickname=" + nickname + "]";
        }
    }

    // ===== 제공자 응답 (필요한 칸만 읽음) =====

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(@JsonProperty("access_token") String accessToken) {

        @Override
        public String toString() {
            return "TokenResponse[accessToken=***]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KakaoUser(@JsonProperty("id") Long id, @JsonProperty("kakao_account") KakaoAccount kakaoAccount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KakaoAccount(@JsonProperty("profile") KakaoProfile profile) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KakaoProfile(@JsonProperty("nickname") String nickname) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record NaverUser(@JsonProperty("resultcode") String resultCode, @JsonProperty("response") NaverResponse response) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record NaverResponse(@JsonProperty("id") String id, @JsonProperty("nickname") String nickname) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GoogleUser(@JsonProperty("sub") String sub, @JsonProperty("name") String name) {
    }
}
