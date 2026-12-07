package com.planmate.auth.client;

import com.planmate.auth.client.OAuthClient.Credentials;
import com.planmate.auth.client.OAuthClient.ProfileWithToken;
import com.planmate.auth.client.OAuthClient.UnlinkOutcome;
import com.planmate.auth.client.OAuthClient.UnlinkResult;
import com.planmate.member.entity.Member.Provider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.SocketTimeoutException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** ACC-06-04 소셜 연결 해제·탈퇴 확인용 토큰·계정 고르기 주소 (외부 호출 없이 MockRestServiceServer) */
class OAuthClientUnlinkTest {

    private static final String FRONTEND_URL = "http://localhost:5173";
    private static final String ADMIN_KEY = "kakao-admin-key-test";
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
        client = new OAuthClient(builder, builder, FRONTEND_URL, ALL_KEYS, ADMIN_KEY);
    }

    // ===== 카카오 =====

    @Test
    void 카카오는_어드민_키로_사용자_ID_기준_연결_끊기_성공하면_DONE() {
        server.expect(requestTo(OAuthClient.KAKAO_UNLINK_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "KakaoAK " + ADMIN_KEY))
                .andExpect(content().string(containsString("target_id_type=user_id")))
                .andExpect(content().string(containsString("target_id=12345")))
                .andRespond(withSuccess("{\"id\":12345}", MediaType.APPLICATION_JSON));

        assertThat(client.unlink(Provider.KAKAO, "12345", null)).isEqualTo(UnlinkResult.done());
        server.verify();
    }

    @Test
    void 카카오_오류_코드_마이너스101은_이미_연결_안_됨이라_DONE() {
        server.expect(requestTo(OAuthClient.KAKAO_UNLINK_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"msg\":\"NotRegisteredUserException\",\"code\":-101}"));

        assertThat(client.unlink(Provider.KAKAO, "12345", null)).isEqualTo(UnlinkResult.done());
    }

    @Test
    void 카카오_다른_400과_401은_FAILED와_HTTP_상태_코드만() {
        server.expect(requestTo(OAuthClient.KAKAO_UNLINK_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"msg\":\"something secret\",\"code\":-2}"));
        server.expect(requestTo(OAuthClient.KAKAO_UNLINK_URL))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        UnlinkResult badRequest = client.unlink(Provider.KAKAO, "12345", null);
        assertThat(badRequest).isEqualTo(UnlinkResult.failed("UNLINK_REJECTED_400"));
        assertThat(badRequest.toString()).doesNotContain("something secret"); // 응답 원문은 남기지 않음
        assertThat(client.unlink(Provider.KAKAO, "12345", null)).isEqualTo(UnlinkResult.failed("UNLINK_REJECTED_401"));
    }

    @Test
    void 카카오_시간_초과는_UNLINK_TIMEOUT() {
        server.expect(requestTo(OAuthClient.KAKAO_UNLINK_URL))
                .andRespond(request -> {
                    throw new SocketTimeoutException("read timed out");
                });

        assertThat(client.unlink(Provider.KAKAO, "12345", null)).isEqualTo(UnlinkResult.failed("UNLINK_TIMEOUT"));
    }

    @Test
    void 카카오_어드민_키가_없으면_부르지_않고_PENDING_UNLINK_NOT_CONFIGURED() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer noCall = MockRestServiceServer.bindTo(builder).build();
        OAuthClient noKey = new OAuthClient(builder, builder, FRONTEND_URL, ALL_KEYS, "  ");

        assertThat(noKey.unlink(Provider.KAKAO, "12345", null)).isEqualTo(UnlinkResult.pending("UNLINK_NOT_CONFIGURED"));
        noCall.verify(); // 요청 없음
    }

    // ===== 네이버·구글 =====

    @Test
    void 네이버는_접근_토큰_삭제_result_success면_DONE() {
        server.expect(requestTo(OAuthClient.NAVER_TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("grant_type=delete")))
                .andExpect(content().string(containsString("access_token=naver-token")))
                .andExpect(content().string(containsString("service_provider=NAVER")))
                .andRespond(withSuccess("{\"access_token\":\"naver-token\",\"result\":\"success\"}", MediaType.APPLICATION_JSON));

        assertThat(client.unlink(Provider.NAVER, null, "naver-token")).isEqualTo(UnlinkResult.done());
        server.verify();
    }

    @Test
    void 네이버가_200이어도_error면_FAILED_UNLINK_PROVIDER_ERROR() {
        server.expect(requestTo(OAuthClient.NAVER_TOKEN_URL))
                .andRespond(withSuccess("{\"error\":\"invalid_request\",\"error_description\":\"x\"}", MediaType.APPLICATION_JSON));

        assertThat(client.unlink(Provider.NAVER, null, "naver-token")).isEqualTo(UnlinkResult.failed("UNLINK_PROVIDER_ERROR"));
    }

    @Test
    void 구글은_토큰_revoke_200이면_DONE이고_400이면_FAILED() {
        server.expect(requestTo(OAuthClient.GOOGLE_REVOKE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("token=google-token")))
                .andRespond(withSuccess());
        server.expect(requestTo(OAuthClient.GOOGLE_REVOKE_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThat(client.unlink(Provider.GOOGLE, null, "google-token")).isEqualTo(UnlinkResult.done());
        assertThat(client.unlink(Provider.GOOGLE, null, "google-token")).isEqualTo(UnlinkResult.failed("UNLINK_REJECTED_400"));
    }

    @Test
    void 네이버_구글은_토큰이_없으면_FAILED_UNLINK_TOKEN_MISSING_키가_없으면_PENDING() {
        assertThat(client.unlink(Provider.NAVER, null, null)).isEqualTo(UnlinkResult.failed("UNLINK_TOKEN_MISSING"));
        assertThat(client.unlink(Provider.GOOGLE, null, " ")).isEqualTo(UnlinkResult.failed("UNLINK_TOKEN_MISSING"));

        OAuthClient noKey = new OAuthClient(RestClient.builder(), RestClient.builder(), FRONTEND_URL, Map.of(
                Provider.KAKAO, new Credentials("", ""), Provider.NAVER, new Credentials("", ""),
                Provider.GOOGLE, new Credentials("", "")), ADMIN_KEY);
        assertThat(noKey.unlink(Provider.NAVER, null, "t")).isEqualTo(UnlinkResult.pending("UNLINK_NOT_CONFIGURED"));
        assertThat(noKey.unlink(Provider.GOOGLE, null, "t").outcome()).isEqualTo(UnlinkOutcome.PENDING);
    }

    // ===== 탈퇴 확인용 토큰·주소 =====

    @Test
    void 탈퇴_확인용은_사용자_정보와_토큰을_돌려주고_toString에서_토큰을_가린다() {
        server.expect(requestTo(OAuthClient.NAVER_TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"naver-access-token\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(OAuthClient.NAVER_USER_URL))
                .andRespond(withSuccess("{\"resultcode\":\"00\",\"response\":{\"id\":\"naver-user-1\",\"nickname\":\"닉\"}}",
                        MediaType.APPLICATION_JSON));

        ProfileWithToken result = client.fetchProfileWithToken(Provider.NAVER, "code", "state");

        assertThat(result.profile().providerUserId()).isEqualTo("naver-user-1");
        assertThat(result.accessToken()).isEqualTo("naver-access-token");
        assertThat(result.toString()).doesNotContain("naver-access-token", "naver-user-1");
    }

    @Test
    void 구글_탈퇴_확인_주소만_prompt_select_account() {
        var forWithdraw = UriComponentsBuilder.fromUriString(client.buildAuthorizationUrl(Provider.GOOGLE, "s", true)).build();
        var forLogin = UriComponentsBuilder.fromUriString(client.buildAuthorizationUrl(Provider.GOOGLE, "s")).build();
        var naverWithdraw = UriComponentsBuilder.fromUriString(client.buildAuthorizationUrl(Provider.NAVER, "s", true)).build();

        assertThat(forWithdraw.getQueryParams().getFirst("prompt")).isEqualTo("select_account");
        assertThat(forLogin.getQueryParams().containsKey("prompt")).isFalse();
        assertThat(naverWithdraw.getQueryParams().containsKey("prompt")).isFalse();
    }
}
