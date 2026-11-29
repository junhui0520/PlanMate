package com.planmate.auth.client;

import com.planmate.auth.client.OAuthClient.Credentials;
import com.planmate.auth.client.OAuthClient.OAuthProfile;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.entity.Member.Provider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** ACC-03-01 제공자 인가 주소·토큰 교환·사용자 정보 파싱·실패 변환 (가짜 서버) */
class OAuthClientTest {

    private static final String FRONTEND_URL = "http://localhost:5173/";
    private static final Map<Provider, Credentials> ALL_KEYS = Map.of(
            Provider.KAKAO, new Credentials("kakao-id", "kakao-secret"),
            Provider.NAVER, new Credentials("naver-id", "naver-secret"),
            Provider.GOOGLE, new Credentials("google-id", "google-secret"));

    private MockRestServiceServer server;
    private OAuthClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new OAuthClient(builder, FRONTEND_URL, ALL_KEYS);
    }

    // ===== 인가 주소 =====

    @Test
    void 카카오_인가_주소_파라미터() {
        UriComponents uri = parse(client.buildAuthorizationUrl(Provider.KAKAO, "state-abc_123"));

        assertThat(uri.getScheme() + "://" + uri.getHost() + uri.getPath()).isEqualTo(OAuthClient.KAKAO_AUTHORIZE_URL);
        MultiValueMap<String, String> query = uri.getQueryParams();
        assertThat(query.getFirst("response_type")).isEqualTo("code");
        assertThat(query.getFirst("client_id")).isEqualTo("kakao-id");
        // 끝의 '/'는 지우고, ':'·'/'까지 인코딩
        assertThat(query.getFirst("redirect_uri")).isEqualTo("http%3A%2F%2Flocalhost%3A5173%2Foauth%2Fcallback%2Fkakao");
        assertThat(query.getFirst("state")).isEqualTo("state-abc_123");
        assertThat(query.containsKey("scope")).isFalse();
    }

    @Test
    void 네이버_인가_주소_파라미터() {
        UriComponents uri = parse(client.buildAuthorizationUrl(Provider.NAVER, "s1"));

        assertThat(uri.getHost()).isEqualTo("nid.naver.com");
        assertThat(uri.getPath()).isEqualTo("/oauth2.0/authorize");
        assertThat(uri.getQueryParams().getFirst("client_id")).isEqualTo("naver-id");
        assertThat(uri.getQueryParams().getFirst("redirect_uri"))
                .isEqualTo("http%3A%2F%2Flocalhost%3A5173%2Foauth%2Fcallback%2Fnaver");
        assertThat(uri.getQueryParams().getFirst("state")).isEqualTo("s1");
        assertThat(uri.getQueryParams().getFirst("response_type")).isEqualTo("code");
    }

    @Test
    void 구글_인가_주소에는_scope_openid_profile() {
        UriComponents uri = parse(client.buildAuthorizationUrl(Provider.GOOGLE, "s2"));

        assertThat(uri.getHost()).isEqualTo("accounts.google.com");
        assertThat(uri.getPath()).isEqualTo("/o/oauth2/v2/auth");
        assertThat(uri.getQueryParams().getFirst("client_id")).isEqualTo("google-id");
        assertThat(uri.getQueryParams().getFirst("redirect_uri"))
                .isEqualTo("http%3A%2F%2Flocalhost%3A5173%2Foauth%2Fcallback%2Fgoogle");
        assertThat(uri.getQueryParams().getFirst("scope")).isEqualTo("openid%20profile");
        assertThat(uri.getQueryParams().getFirst("response_type")).isEqualTo("code");
        assertThat(uri.getQueryParams().getFirst("state")).isEqualTo("s2");
    }

    // ===== 토큰 + 사용자 정보 =====

    @Test
    void 카카오_숫자_id는_문자열로_닉네임은_앞뒤_공백_제거() {
        server.expect(requestTo(OAuthClient.KAKAO_TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "client_id", "kakao-id", "client_secret", "kakao-secret",
                        "code", "the-code", "redirect_uri", "http://localhost:5173/oauth/callback/kakao")))
                .andRespond(withSuccess("{\"access_token\":\"kakao-token\",\"token_type\":\"bearer\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(OAuthClient.KAKAO_USER_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer kakao-token"))
                .andRespond(withSuccess("""
                        {"id":1234567890123,"connected_at":"2026-11-29T00:00:00Z",
                         "kakao_account":{"profile":{"nickname":"  여행자  "}}}
                        """, MediaType.APPLICATION_JSON));

        OAuthProfile profile = client.fetchProfile(Provider.KAKAO, "the-code", "the-state");

        assertThat(profile.providerUserId()).isEqualTo("1234567890123");
        assertThat(profile.nickname()).isEqualTo("여행자");
        server.verify();
    }

    @Test
    void 카카오_닉네임_동의_안_하면_null() {
        expectToken(OAuthClient.KAKAO_TOKEN_URL);
        server.expect(requestTo(OAuthClient.KAKAO_USER_URL))
                .andRespond(withSuccess("{\"id\":42,\"kakao_account\":{}}", MediaType.APPLICATION_JSON));

        OAuthProfile profile = client.fetchProfile(Provider.KAKAO, "c", "s");

        assertThat(profile.providerUserId()).isEqualTo("42");
        assertThat(profile.nickname()).isNull();
    }

    @Test
    void 네이버_토큰_요청에는_state를_넣고_redirect_uri는_빼고_resultcode_00이면_성공() {
        server.expect(requestTo(OAuthClient.NAVER_TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "client_id", "naver-id", "client_secret", "naver-secret",
                        "code", "c", "state", "s")))
                .andExpect(content().string(not(containsString("redirect_uri"))))
                .andRespond(withSuccess("{\"access_token\":\"naver-token\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(OAuthClient.NAVER_USER_URL))
                .andExpect(header("Authorization", "Bearer naver-token"))
                .andRespond(withSuccess("""
                        {"resultcode":"00","message":"success","response":{"id":"naver-abc","nickname":"네이버여행자"}}
                        """, MediaType.APPLICATION_JSON));

        OAuthProfile profile = client.fetchProfile(Provider.NAVER, "c", "s");

        assertThat(profile.providerUserId()).isEqualTo("naver-abc");
        assertThat(profile.nickname()).isEqualTo("네이버여행자");
        server.verify();
    }

    @Test
    void 구글_sub와_name_name이_없으면_null() {
        server.expect(requestTo(OAuthClient.GOOGLE_TOKEN_URL))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "client_id", "google-id", "client_secret", "google-secret",
                        "code", "c", "redirect_uri", "http://localhost:5173/oauth/callback/google")))
                .andRespond(withSuccess("{\"access_token\":\"google-token\",\"id_token\":\"ignored\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(OAuthClient.GOOGLE_USER_URL))
                .andExpect(header("Authorization", "Bearer google-token"))
                .andRespond(withSuccess("{\"sub\":\"1098765\"}", MediaType.APPLICATION_JSON));

        OAuthProfile profile = client.fetchProfile(Provider.GOOGLE, "c", "s");

        assertThat(profile.providerUserId()).isEqualTo("1098765");
        assertThat(profile.nickname()).isNull();
    }

    // ===== 실패 → 그 제공자 오류 =====

    @Test
    void 토큰_4xx는_그_제공자_실패이고_원래_예외를_붙이지_않는다() {
        server.expect(requestTo(OAuthClient.KAKAO_TOKEN_URL))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .body("{\"error\":\"invalid_client\",\"error_code\":\"KOE010\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile(Provider.KAKAO, "c", "s"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.KAKAO_LOGIN_FAILED);
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void 네이버_토큰이_200이어도_error면_실패() {
        server.expect(requestTo(OAuthClient.NAVER_TOKEN_URL))
                .andRespond(withSuccess("{\"error\":\"invalid_request\",\"error_description\":\"no valid data\"}",
                        MediaType.APPLICATION_JSON));

        assertFailed(Provider.NAVER, ErrorCode.NAVER_LOGIN_FAILED);
    }

    @Test
    void 사용자_정보_5xx는_그_제공자_실패() {
        expectToken(OAuthClient.GOOGLE_TOKEN_URL);
        server.expect(requestTo(OAuthClient.GOOGLE_USER_URL)).andRespond(withServerError());

        assertFailed(Provider.GOOGLE, ErrorCode.GOOGLE_LOGIN_FAILED);
    }

    @Test
    void 사용자_정보에_id가_없으면_실패() {
        expectToken(OAuthClient.NAVER_TOKEN_URL);
        server.expect(requestTo(OAuthClient.NAVER_USER_URL))
                .andRespond(withSuccess("{\"resultcode\":\"00\",\"response\":{\"nickname\":\"x\"}}", MediaType.APPLICATION_JSON));

        assertFailed(Provider.NAVER, ErrorCode.NAVER_LOGIN_FAILED);
    }

    @Test
    void 카카오_id가_없으면_실패() {
        expectToken(OAuthClient.KAKAO_TOKEN_URL);
        server.expect(requestTo(OAuthClient.KAKAO_USER_URL))
                .andRespond(withSuccess("{\"kakao_account\":{}}", MediaType.APPLICATION_JSON));

        assertFailed(Provider.KAKAO, ErrorCode.KAKAO_LOGIN_FAILED);
    }

    @Test
    void 네이버_resultcode가_00이_아니면_실패() {
        expectToken(OAuthClient.NAVER_TOKEN_URL);
        server.expect(requestTo(OAuthClient.NAVER_USER_URL))
                .andRespond(withSuccess("{\"resultcode\":\"024\",\"message\":\"Authentication failed\"}",
                        MediaType.APPLICATION_JSON));

        assertFailed(Provider.NAVER, ErrorCode.NAVER_LOGIN_FAILED);
    }

    // ===== 키 없음 =====

    @Test
    void 키가_없으면_isConfigured_false_그_제공자만_실패() {
        OAuthClient partial = new OAuthClient(RestClient.builder(), FRONTEND_URL, Map.of(
                Provider.KAKAO, new Credentials("kakao-id", ""),
                Provider.NAVER, new Credentials("", "naver-secret"),
                Provider.GOOGLE, new Credentials("google-id", "google-secret")));

        assertThat(partial.isConfigured(Provider.KAKAO)).isFalse();
        assertThat(partial.isConfigured(Provider.NAVER)).isFalse();
        assertThat(partial.isConfigured(Provider.GOOGLE)).isTrue();
        assertThatThrownBy(() -> partial.buildAuthorizationUrl(Provider.KAKAO, "s"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.KAKAO_LOGIN_FAILED));
        assertThatThrownBy(() -> partial.fetchProfile(Provider.NAVER, "c", "s"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NAVER_LOGIN_FAILED));
    }

    @Test
    void 키_값은_toString에_남지_않는다() {
        assertThat(new Credentials("kakao-id", "kakao-secret").toString()).doesNotContain("kakao-id", "kakao-secret");
        assertThat(new OAuthProfile("12345", "여행자").toString()).doesNotContain("12345");
    }

    // ===== 닉네임 정리 =====

    @Test
    void 제공자_닉네임은_100자로_자르고_비면_null() {
        assertThat(OAuthClient.normalizeNickname("   ")).isNull();
        assertThat(OAuthClient.normalizeNickname(null)).isNull();
        assertThat(OAuthClient.normalizeNickname("가".repeat(150))).hasSize(100);
        // 이모지(서로게이트 쌍)를 반으로 자르지 않는다
        String emoji = "😀".repeat(120);
        String cut = OAuthClient.normalizeNickname(emoji);
        assertThat(cut.codePointCount(0, cut.length())).isEqualTo(100);
    }

    private void expectToken(String tokenUrl) {
        server.expect(requestTo(tokenUrl))
                .andRespond(withSuccess("{\"access_token\":\"token\"}", MediaType.APPLICATION_JSON));
    }

    private void assertFailed(Provider provider, ErrorCode expected) {
        assertThatThrownBy(() -> client.fetchProfile(provider, "c", "s"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static UriComponents parse(String url) {
        return UriComponentsBuilder.fromUriString(url).build(true);
    }
}
