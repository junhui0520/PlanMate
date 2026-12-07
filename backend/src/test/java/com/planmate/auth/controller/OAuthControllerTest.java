package com.planmate.auth.controller;

import com.planmate.auth.client.OAuthClient;
import com.planmate.auth.dto.SocialSignupInfoResponse;
import com.planmate.auth.dto.SocialSignupRequest;
import com.planmate.auth.repository.LoginAttemptRepository;
import com.planmate.auth.service.AuthHasher;
import com.planmate.auth.service.LoginService;
import com.planmate.auth.service.OAuthService;
import com.planmate.auth.service.OAuthService.SocialLoginResult;
import com.planmate.collab.service.SyncService;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import com.planmate.common.security.SessionPolicyFilter;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.HomeAddressLocator;
import com.planmate.member.service.SocialUnlinkService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.MapSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ACC-03-01·02 소셜 인증·최초 가입 API 응답 모양·제공자 경로·입력 검사·CSRF·로그인 세션.
 * 소셜 서비스는 가짜, 로그인 서비스는 실제 객체(세션·CSRF 교체를 보려고)이고 저장소·체커만 가짜.
 */
@WebMvcTest(OAuthController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, LoginService.class})
class OAuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OAuthService oauthService;

    @MockitoBean
    private MemberRepository memberRepository;

    @MockitoBean
    private LoginAttemptRepository loginAttemptRepository;

    @MockitoBean
    private AuthHasher authHasher;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    // 실제 LoginService가 받는 세션 저장소 (ACC-04 모든 로그인 끝내기용, 이 테스트에서는 쓰지 않음)
    @MockitoBean
    private FindByIndexNameSessionRepository<MapSession> sessionRepository;

    // 실제 LoginService가 받는 B 실시간 연결 서비스 (ACC-04 모든 로그인 끝내기용, 이 테스트에서는 쓰지 않음)
    @MockitoBean
    private SyncService syncService;

    // 소셜 가입 집 주소 위치 확인 (ACC-05-02)
    @MockitoBean
    private HomeAddressLocator homeAddressLocator;

    // ACC-06-04 탈퇴 뒤 소셜 연결 해제
    @MockitoBean
    private SocialUnlinkService socialUnlinkService;

    // ===== 제공자 경로 =====

    @Test
    void start_성공하면_인증_주소를_돌려준다() throws Exception {
        // 세션 만들기는 서비스가 키를 확인한 뒤에 한다 (OAuthServiceTest, 아래 직접 호출 테스트)
        given(oauthService.start(eq(Provider.KAKAO), eq("/trips"), any(HttpServletRequest.class)))
                .willReturn("https://kauth.kakao.com/oauth/authorize?x=1");

        postJson("/api/auth/oauth/kakao/start", "{\"returnTo\":\"/trips\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.authorizationUrl").value("https://kauth.kakao.com/oauth/authorize?x=1"))
                .andExpect(jsonPath("$.message").isEmpty());
    }

    @Test
    void start_본문이_없어도_된다() throws Exception {
        given(oauthService.start(eq(Provider.GOOGLE), isNull(), any(HttpServletRequest.class))).willReturn("https://g.example");

        mockMvc.perform(post("/api/auth/oauth/google/start").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authorizationUrl").value("https://g.example"));
    }

    @Test
    void apple_email_대문자_제공자는_404_API_NOT_FOUND() throws Exception {
        for (String provider : new String[]{"apple", "email", "KAKAO", "line"}) {
            postJson("/api/auth/oauth/" + provider + "/start", "{}")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.data.code").value("API_NOT_FOUND"));
            postJson("/api/auth/oauth/" + provider + "/callback", "{\"code\":\"c\",\"state\":\"s\"}")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.data.code").value("API_NOT_FOUND"));
        }
        verifyNoInteractions(oauthService);
    }

    @Test
    void returnTo가_500자를_넘으면_INVALID_INPUT() throws Exception {
        postJson("/api/auth/oauth/kakao/start", "{\"returnTo\":\"/" + "a".repeat(500) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verifyNoInteractions(oauthService);
    }

    @Test
    void 키가_없는_제공자의_start는_그_제공자_문구() throws Exception {
        given(oauthService.start(eq(Provider.NAVER), any(), any(HttpServletRequest.class)))
                .willThrow(new BusinessException(ErrorCode.NAVER_LOGIN_FAILED));

        postJson("/api/auth/oauth/naver/start", "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("NAVER_LOGIN_FAILED"))
                .andExpect(jsonPath("$.message").value("네이버 로그인에 실패했어요. 다시 시도해 주세요."));
    }

    // ===== callback =====

    @Test
    void callback_code가_비면_INVALID_INPUT() throws Exception {
        postJson("/api/auth/oauth/kakao/callback", "{\"code\":\"\",\"state\":\"s\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("code", "입력값을 확인해 주세요."));
        postJson("/api/auth/oauth/kakao/callback", "{\"code\":\"" + "c".repeat(513) + "\",\"state\":\"s\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("code", "입력값을 확인해 주세요."));
        postJson("/api/auth/oauth/kakao/callback", "{\"code\":\"c\",\"state\":\"" + "s".repeat(257) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("state", "입력값을 확인해 주세요."));
        verifyNoInteractions(oauthService);
    }

    @Test
    void callback_기존_회원이면_세션을_새로_만들어_LOGGED_IN() throws Exception {
        given(oauthService.callback(eq(Provider.KAKAO), eq("the-code"), eq("the-state"), any(HttpSession.class)))
                .willReturn(new SocialLoginResult(member(Member.SystemRole.USER), "/trips/3", false));
        MockHttpSession oldSession = new MockHttpSession();

        MvcResult result = mockMvc.perform(post("/api/auth/oauth/kakao/callback").with(csrf()).session(oldSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"the-code\",\"state\":\"the-state\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.result").value("LOGGED_IN"))
                .andExpect(jsonPath("$.data.member.memberId").value(1))
                .andExpect(jsonPath("$.data.member.nickname").value("여행자"))
                .andExpect(jsonPath("$.data.member.systemRole").value("USER"))
                .andExpect(jsonPath("$.data.member.provider").value("KAKAO")) // ACC-04-01 화면 분기용
                .andExpect(jsonPath("$.data.returnTo").value("/trips/3"))
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andReturn();

        HttpSession newSession = result.getRequest().getSession(false);
        assertThat(oldSession.isInvalid()).isTrue();
        assertThat(newSession).isNotSameAs(oldSession);
        assertThat(newSession.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNotNull();
        assertThat(newSession.getAttribute(SessionPolicyFilter.LOGIN_AT_ATTRIBUTE)).isNotNull();
    }

    @Test
    void callback_탈퇴_확인이면_세션을_끝내고_연결_해제한_뒤_WITHDRAWN과_해제_결과() throws Exception {
        given(oauthService.callback(eq(Provider.NAVER), eq("c"), eq("s"), any(HttpSession.class)))
                .willReturn(new SocialLoginResult(null, null, false,
                        new OAuthService.Withdrawn(7L, Provider.NAVER, "naver-access-token")));
        given(socialUnlinkService.unlinkAfterWithdrawal(7L, Provider.NAVER, "naver-access-token"))
                .willReturn(WithdrawalJob.UnlinkStatus.DONE);
        MockHttpSession loginSession = new MockHttpSession();

        mockMvc.perform(post("/api/auth/oauth/naver/callback").with(csrf()).session(loginSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"c\",\"state\":\"s\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("WITHDRAWN"))
                .andExpect(jsonPath("$.data.member").value(nullValue()))
                .andExpect(jsonPath("$.data.unlinkStatus").value("DONE"))
                .andExpect(content().string(not(containsString("naver-access-token"))));

        assertThat(loginSession.isInvalid()).isTrue(); // 이 기기 로그인 끝
        verify(sessionRepository).findByPrincipalName("7"); // 다른 기기 로그인도 끝 (endAllSessions)
        verify(socialUnlinkService).unlinkAfterWithdrawal(7L, Provider.NAVER, "naver-access-token");
    }

    @Test
    void callback_처음이면_SIGNUP_REQUIRED_member와_returnTo는_null() throws Exception {
        given(oauthService.callback(eq(Provider.NAVER), anyString(), anyString(), any()))
                .willReturn(new SocialLoginResult(null, null, false));

        postJson("/api/auth/oauth/naver/callback", "{\"code\":\"c\",\"state\":\"s\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("SIGNUP_REQUIRED"))
                .andExpect(jsonPath("$.data.member").value(nullValue()))
                .andExpect(jsonPath("$.data.returnTo").value(nullValue()));
    }

    @Test
    void callback_실패는_그_제공자_문구() throws Exception {
        given(oauthService.callback(eq(Provider.GOOGLE), anyString(), anyString(), any()))
                .willThrow(new BusinessException(ErrorCode.GOOGLE_LOGIN_FAILED));

        postJson("/api/auth/oauth/google/callback", "{\"code\":\"c\",\"state\":\"s\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("GOOGLE_LOGIN_FAILED"))
                .andExpect(jsonPath("$.message").value("구글 로그인에 실패했어요. 다시 시도해 주세요."));
    }

    // ===== 가입 대기 조회 =====

    @Test
    void GET_signup_가입_대기가_있으면_제공자와_제안_닉네임() throws Exception {
        given(oauthService.findPendingSignup(any())).willReturn(new SocialSignupInfoResponse("KAKAO", "카카오닉"));

        mockMvc.perform(get("/api/auth/oauth/signup").session(new MockHttpSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.provider").value("KAKAO"))
                .andExpect(jsonPath("$.data.suggestedNickname").value("카카오닉"));
    }

    @Test
    void GET_signup_가입_대기가_없으면_data_null() throws Exception {
        mockMvc.perform(get("/api/auth/oauth/signup"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    /*
     * 세션을 새로 만들지 않는지는 컨트롤러를 직접 불러 본다.
     * MockMvc에서는 csrf() 후처리기가 공유 CsrfFilter의 저장소를 세션 방식으로 바꿔 두어,
     * 앞 테스트 순서에 따라 CSRF 필터가 세션을 만든다(실제 서버는 쿠키 저장소라 만들지 않음, bootRun + curl로 확인).
     */
    @Test
    void 키가_없는_제공자의_start는_세션을_만들지_않는다() {
        // 실제 서비스 + 키 없는 OAuthClient(가짜 기본값 isConfigured=false)
        OAuthService realService = new OAuthService(mock(OAuthClient.class), memberRepository, authHasher, null, null,
                mock(org.springframework.transaction.PlatformTransactionManager.class), null, null);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/oauth/naver/start");

        assertThatThrownBy(() -> new OAuthController(realService, null, null, null).start("naver", null, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NAVER_LOGIN_FAILED));
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void GET_signup_세션이_없으면_서비스에_null을_넘기고_세션을_만들지_않는다() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/oauth/signup");

        new OAuthController(oauthService, null, null, null).signupInfo(request);

        verify(oauthService).findPendingSignup(isNull());
        assertThat(request.getSession(false)).isNull();
    }

    // ===== 최초 가입 =====

    @Test
    void POST_signup_닉네임이_비면_오류_하나만() throws Exception {
        for (String nickname : new String[]{"", "   "}) {
            postJson("/api/auth/oauth/signup", signupBody(nickname, true))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.data.fieldErrors", hasSize(1)))
                    .andExpect(fieldMessage("nickname", "사용할 닉네임을 입력해 주세요."));
        }
        postJson("/api/auth/oauth/signup", "{\"requiredAgreed\":true,\"homeAddress\":" + HOME_ADDRESS_JSON + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.fieldErrors", hasSize(1)))
                .andExpect(fieldMessage("nickname", "사용할 닉네임을 입력해 주세요."));
        verify(oauthService, never()).signup(any(), any());
    }

    @Test
    void POST_signup_닉네임_규칙_위반은_규칙_문구() throws Exception {
        for (String nickname : new String[]{"a", "여행 자", "id***", "가".repeat(13)}) {
            postJson("/api/auth/oauth/signup", signupBody(nickname, true))
                    .andExpect(status().isBadRequest())
                    .andExpect(fieldMessage("nickname", "닉네임은 한글·영문·숫자·밑줄로 2~12자 입력해 주세요."));
        }
    }

    @Test
    void POST_signup_예약어는_nicknameAllowed() throws Exception {
        postJson("/api/auth/oauth/signup", signupBody("AdMin", true))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("nicknameAllowed", "사용할 수 없는 닉네임이에요."));
    }

    @Test
    void POST_signup_필수_확인이_true가_아니면_requiredAgreed() throws Exception {
        postJson("/api/auth/oauth/signup", signupBody("여행자", false))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("requiredAgreed", "입력값을 확인해 주세요."));
        postJson("/api/auth/oauth/signup", "{\"nickname\":\"여행자\",\"homeAddress\":" + HOME_ADDRESS_JSON + "}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("requiredAgreed", "입력값을 확인해 주세요."));
        verify(oauthService, never()).signup(any(), any());
    }

    @Test
    void POST_signup_성공하면_로그인_세션과_LOGGED_IN() throws Exception {
        given(oauthService.signup(any(SocialSignupRequest.class), any(HttpSession.class)))
                .willReturn(new SocialLoginResult(member(Member.SystemRole.USER), "/trips", false));

        MvcResult result = mockMvc.perform(post("/api/auth/oauth/signup").with(csrf()).session(new MockHttpSession())
                        .contentType(MediaType.APPLICATION_JSON).content(signupBody("여행자_1", true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("LOGGED_IN"))
                .andExpect(jsonPath("$.data.member.memberId").value(1))
                .andExpect(jsonPath("$.data.member.systemRole").value("USER"))
                .andExpect(jsonPath("$.data.member.provider").value("KAKAO"))
                .andExpect(jsonPath("$.data.returnTo").value("/trips"))
                .andExpect(jsonPath("$.data.restored").value(false))
                .andReturn();
        assertThat(result.getRequest().getSession(false)
                .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNotNull();
    }

    @Test
    void POST_signup_탈퇴_후_2주_안_재가입이면_restored_true() throws Exception {
        given(oauthService.signup(any(SocialSignupRequest.class), any(HttpSession.class)))
                .willReturn(new SocialLoginResult(member(Member.SystemRole.USER), "/trips", true));

        mockMvc.perform(post("/api/auth/oauth/signup").with(csrf()).session(new MockHttpSession())
                        .contentType(MediaType.APPLICATION_JSON).content(signupBody("여행자_1", true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("LOGGED_IN"))
                .andExpect(jsonPath("$.data.restored").value(true));
    }

    @Test
    void POST_signup_가입_대기가_없으면_SOCIAL_SIGNUP_EXPIRED() throws Exception {
        given(oauthService.signup(any(), any())).willThrow(new BusinessException(ErrorCode.SOCIAL_SIGNUP_EXPIRED));

        postJson("/api/auth/oauth/signup", signupBody("여행자", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("SOCIAL_SIGNUP_EXPIRED"))
                .andExpect(jsonPath("$.message").value("가입 확인 시간이 지났어요. 로그인을 다시 진행해 주세요."));
    }

    // ===== ACC-05-02 소셜 가입 집 주소 =====

    @Test
    void POST_signup_집_주소가_없으면_homeAddress_필드_오류이고_위치_확인도_가입도_하지_않는다() throws Exception {
        postJson("/api/auth/oauth/signup", "{\"nickname\":\"여행자\",\"requiredAgreed\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.fieldErrors", hasSize(1)))
                .andExpect(fieldMessage("homeAddress", "집 주소를 입력해 주세요."));
        postJson("/api/auth/oauth/signup",
                "{\"nickname\":\"여행자\",\"requiredAgreed\":true,\"homeAddress\":{\"zipCode\":\"\",\"address\":\" \"}}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("homeAddress.zipCode", "집 주소를 입력해 주세요."))
                .andExpect(fieldMessage("homeAddress.address", "집 주소를 입력해 주세요."));
        verify(homeAddressLocator, never()).requireLocated(any());
        verify(oauthService, never()).signup(any(), any());
    }

    @Test
    void POST_signup_집_주소_위치_확인을_가입_서비스보다_먼저_부른다() throws Exception {
        given(oauthService.signup(any(SocialSignupRequest.class), any()))
                .willReturn(new SocialLoginResult(member(Member.SystemRole.USER), "/trips", false));

        postJson("/api/auth/oauth/signup", signupBody("여행자_1", true)).andExpect(status().isOk());

        InOrder order = inOrder(homeAddressLocator, oauthService);
        order.verify(homeAddressLocator).requireLocated(any(HomeAddressRequest.class));
        order.verify(oauthService).signup(any(SocialSignupRequest.class), any());
    }

    @Test
    void POST_signup_집_주소_위치_확인에_실패하면_가입_서비스를_부르지_않는다() throws Exception {
        willThrow(new BusinessException(ErrorCode.HOME_ADDRESS_SAVE_FAILED)).given(homeAddressLocator).requireLocated(any());

        postJson("/api/auth/oauth/signup", signupBody("여행자_1", true))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.data.code").value("HOME_ADDRESS_SAVE_FAILED"))
                .andExpect(jsonPath("$.message").value("저장하지 못했어요. 다시 시도해 주세요."));
        verify(oauthService, never()).signup(any(), any());
    }

    // ===== CSRF =====

    @Test
    void CSRF_없이_POST하면_403() throws Exception {
        for (String url : new String[]{"/api/auth/oauth/kakao/start", "/api/auth/oauth/kakao/callback",
                "/api/auth/oauth/signup"}) {
            mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"c\",\"state\":\"s\",\"nickname\":\"여행자\",\"requiredAgreed\":true}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.data.code").value("CSRF_TOKEN_INVALID"));
        }
        verifyNoInteractions(oauthService);
    }

    // ===== 도우미 =====

    private static Member member(Member.SystemRole role) {
        Member member = Member.createSocialMember(Provider.KAKAO, "kakao-user-1", "여행자");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "systemRole", role);
        return member;
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static ResultMatcher fieldMessage(String field, String message) {
        return jsonPath("$.data.fieldErrors[?(@.field == '" + field + "')].message").value(hasItem(message));
    }

    // 가입 기본 집 주소 (ACC-05-02 필수, 나머지 주소는 비움)
    private static final String HOME_ADDRESS_JSON = "{\"zipCode\":\"04524\",\"address\":\"서울 중구 세종대로 110\"}";

    private static String signupBody(String nickname, boolean requiredAgreed) {
        return "{\"nickname\":\"" + nickname + "\",\"requiredAgreed\":" + requiredAgreed
                + ",\"homeAddress\":" + HOME_ADDRESS_JSON + "}";
    }
}
