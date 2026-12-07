package com.planmate.auth.service;

import com.planmate.auth.client.OAuthClient;
import com.planmate.auth.client.OAuthClient.OAuthProfile;
import com.planmate.auth.dto.SocialSignupInfoResponse;
import com.planmate.auth.dto.SocialSignupRequest;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.auth.service.OAuthService.OAuthState;
import com.planmate.auth.service.OAuthService.PendingSignup;
import com.planmate.auth.service.OAuthService.SocialLoginResult;
import com.planmate.auth.service.OAuthService.WithdrawPending;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.RejoinService;
import com.planmate.member.service.WithdrawalCleanupService;
import com.planmate.member.service.WithdrawalService;
import com.planmate.common.security.AccountStatusChecker;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** ACC-03-01·02 소셜 인증 시작·복귀·최초 가입, A-U02 탈퇴 후 재가입 (DB·외부 호출 없이) */
@ExtendWith(MockitoExtension.class)
class OAuthServiceTest {

    private static final String PROVIDER_USER_ID = "kakao-user-1";

    @Mock
    private OAuthClient oauthClient;

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private RejoinService rejoinService;

    @Mock
    private WithdrawalCleanupService withdrawalCleanupService;

    @Mock
    private PlatformTransactionManager transactionManager; // 가입 한 트랜잭션 (TransactionTemplate)

    @Mock
    private AccountStatusChecker accountStatusChecker; // ACC-06-04 탈퇴 확인 콜백의 로그인 회원

    @Mock
    private WithdrawalService withdrawalService; // ACC-06-04 실제 탈퇴

    private final AuthHasher authHasher = new AuthHasher("test-secret");
    private OAuthService service;
    private MockHttpSession session;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        service = new OAuthService(oauthClient, memberRepository, authHasher, rejoinService, withdrawalCleanupService,
                transactionManager, accountStatusChecker, withdrawalService);
        session = new MockHttpSession();
        request = new MockHttpServletRequest();
        request.setSession(session);
    }

    // ===== start =====

    @Test
    void start는_state_해시와_returnTo_10분_만료를_세션에_저장하고_인증_주소를_돌려준다() {
        String state = start(Provider.KAKAO, "/trips/3?tab=1");

        OAuthState saved = savedState();
        assertThat(saved.provider()).isEqualTo(Provider.KAKAO);
        assertThat(saved.stateHash()).isEqualTo(authHasher.sha256Hex(state)).isNotEqualTo(state);
        assertThat(saved.returnTo()).isEqualTo("/trips/3?tab=1");
        assertThat(saved.expiresAt()).isBetween(LocalDateTime.now().plusMinutes(9), LocalDateTime.now().plusMinutes(10));
        // 32바이트 → Base64 URL 패딩 없이 43자
        assertThat(state).hasSize(43).matches("^[A-Za-z0-9_-]+$");
    }

    @Test
    void start를_다시_부르면_이전_state를_덮어쓴다() {
        String first = start(Provider.KAKAO, null);
        String second = start(Provider.NAVER, null);

        assertThat(second).isNotEqualTo(first);
        assertThat(savedState().provider()).isEqualTo(Provider.NAVER);
        assertThat(savedState().stateHash()).isEqualTo(authHasher.sha256Hex(second));
    }

    @Test
    void start_키가_없으면_그_제공자_실패이고_세션에_저장하지_않는다() {
        given(oauthClient.isConfigured(Provider.GOOGLE)).willReturn(false);

        assertDenied(() -> service.start(Provider.GOOGLE, null, request), ErrorCode.GOOGLE_LOGIN_FAILED);
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
    }

    @Test
    void start_키가_없으면_세션을_새로_만들지_않는다() {
        given(oauthClient.isConfigured(Provider.NAVER)).willReturn(false);
        MockHttpServletRequest noSession = new MockHttpServletRequest();

        assertDenied(() -> service.start(Provider.NAVER, "/trips", noSession), ErrorCode.NAVER_LOGIN_FAILED);
        assertThat(noSession.getSession(false)).isNull();
        verify(oauthClient, never()).buildAuthorizationUrl(any(), anyString());
    }

    @Test
    void start_키가_있으면_세션이_없을_때_새로_만들어_state를_둔다() {
        given(oauthClient.isConfigured(Provider.KAKAO)).willReturn(true);
        given(oauthClient.buildAuthorizationUrl(eq(Provider.KAKAO), anyString())).willReturn("https://auth.example/authorize");
        MockHttpServletRequest noSession = new MockHttpServletRequest();

        service.start(Provider.KAKAO, null, noSession);

        assertThat(noSession.getSession(false)).isNotNull();
        assertThat(noSession.getSession(false).getAttribute(OAuthService.STATE_ATTRIBUTE)).isInstanceOf(OAuthState.class);
    }

    @Test
    void returnTo_허용_규칙에_어긋나면_오류_없이_null() {
        for (String bad : new String[]{"https://evil.example", "//evil.example", "/\\evil", "/trips\\x", "/a\tb",
                "/login", "/login?x=1", "/signup/social", "/oauth/callback/kakao", "/password", "trips", ""}) {
            start(Provider.KAKAO, bad);
            assertThat(savedState().returnTo()).as(bad).isNull();
        }
        start(Provider.KAKAO, "/loginx");
        assertThat(savedState().returnTo()).isEqualTo("/loginx");
    }

    // ===== callback: state 검사 (일회용) =====

    @Test
    void callback_세션에_state가_없으면_실패() {
        assertDenied(() -> service.callback(Provider.KAKAO, "c", "s", session), ErrorCode.KAKAO_LOGIN_FAILED);
        assertDenied(() -> service.callback(Provider.KAKAO, "c", "s", null), ErrorCode.KAKAO_LOGIN_FAILED);
        verify(oauthClient, never()).fetchProfile(any(), anyString(), anyString());
    }

    @Test
    void callback_state가_틀리면_실패하고_state가_지워져_맞는_값으로_다시_불러도_실패() {
        String state = start(Provider.KAKAO, null);

        assertDenied(() -> service.callback(Provider.KAKAO, "c", "wrong", session), ErrorCode.KAKAO_LOGIN_FAILED);
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
        assertDenied(() -> service.callback(Provider.KAKAO, "c", state, session), ErrorCode.KAKAO_LOGIN_FAILED);
        verify(oauthClient, never()).fetchProfile(any(), anyString(), anyString());
    }

    @Test
    void callback_만료된_state는_실패하고_지워진다() {
        String state = start(Provider.NAVER, null);
        OAuthState saved = savedState();
        session.setAttribute(OAuthService.STATE_ATTRIBUTE, new OAuthState(saved.provider(), saved.stateHash(),
                null, LocalDateTime.now().minusSeconds(1)));

        assertDenied(() -> service.callback(Provider.NAVER, "c", state, session), ErrorCode.NAVER_LOGIN_FAILED);
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
    }

    @Test
    void callback_시작한_제공자와_다르면_그_제공자_실패하고_지워진다() {
        String state = start(Provider.KAKAO, null);

        assertDenied(() -> service.callback(Provider.GOOGLE, "c", state, session), ErrorCode.GOOGLE_LOGIN_FAILED);
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
        assertDenied(() -> service.callback(Provider.KAKAO, "c", state, session), ErrorCode.KAKAO_LOGIN_FAILED);
    }

    // ===== callback: 회원 찾기 =====

    @Test
    void callback_ACTIVE_회원이면_그_회원과_returnTo를_돌려주고_state를_지운다() {
        String state = start(Provider.KAKAO, "/trips");
        Member member = socialMember(Member.Status.ACTIVE);
        given(oauthClient.fetchProfile(Provider.KAKAO, "code", state)).willReturn(new OAuthProfile(PROVIDER_USER_ID, "닉"));
        given(memberRepository.findByProviderAndProviderUserId(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.of(member));

        SocialLoginResult result = service.callback(Provider.KAKAO, "code", state, session);

        assertThat(result.isSignupRequired()).isFalse();
        assertThat(result.member()).isSameAs(member);
        assertThat(result.returnTo()).isEqualTo("/trips");
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
        assertThat(session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE)).isNull();
    }

    @Test
    void callback_탈퇴_처리_중_회원은_2주_안이든_지났든_로그인이_아니라_SIGNUP_REQUIRED() {
        for (LocalDateTime deletedAt : new LocalDateTime[] {LocalDateTime.now().minusDays(1), LocalDateTime.now().minusDays(30)}) {
            String state = start(Provider.KAKAO, "/trips");
            given(oauthClient.fetchProfile(Provider.KAKAO, "code", state)).willReturn(new OAuthProfile(PROVIDER_USER_ID, "닉"));
            given(memberRepository.findByProviderAndProviderUserId(Provider.KAKAO, PROVIDER_USER_ID))
                    .willReturn(Optional.of(withdrawn(deletedAt)));

            SocialLoginResult result = service.callback(Provider.KAKAO, "code", state, session);

            assertThat(result.isSignupRequired()).isTrue();
            assertThat(result.member()).isNull();
            PendingSignup pending = (PendingSignup) session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE);
            assertThat(pending.providerUserId()).isEqualTo(PROVIDER_USER_ID); // 회원 ID는 넣지 않는다(가입 때 다시 찾음)
        }
    }

    @Test
    void callback_처음이면_가입_대기를_10분_저장하고_SIGNUP_REQUIRED() {
        String state = start(Provider.GOOGLE, "/trips/9");
        given(oauthClient.fetchProfile(Provider.GOOGLE, "code", state))
                .willReturn(new OAuthProfile("google-sub-1", "Google User"));
        given(memberRepository.findByProviderAndProviderUserId(Provider.GOOGLE, "google-sub-1")).willReturn(Optional.empty());

        SocialLoginResult result = service.callback(Provider.GOOGLE, "code", state, session);

        assertThat(result.isSignupRequired()).isTrue();
        assertThat(result.returnTo()).isNull();
        PendingSignup pending = (PendingSignup) session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE);
        assertThat(pending.provider()).isEqualTo(Provider.GOOGLE);
        assertThat(pending.providerUserId()).isEqualTo("google-sub-1");
        assertThat(pending.suggestedNickname()).isEqualTo("Google User");
        assertThat(pending.returnTo()).isEqualTo("/trips/9");
        assertThat(pending.expiresAt()).isBetween(LocalDateTime.now().plusMinutes(9), LocalDateTime.now().plusMinutes(10));
        assertThat(pending.toString()).doesNotContain("google-sub-1");
        verify(memberRepository, never()).saveAndFlush(any());
    }

    @Test
    void callback_제공자_실패는_그대로_전달되고_state는_이미_지워져_있다() {
        String state = start(Provider.NAVER, null);
        given(oauthClient.fetchProfile(Provider.NAVER, "code", state))
                .willThrow(new BusinessException(ErrorCode.NAVER_LOGIN_FAILED));

        assertDenied(() -> service.callback(Provider.NAVER, "code", state, session), ErrorCode.NAVER_LOGIN_FAILED);
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
    }

    // ===== 가입 대기 조회 =====

    @Test
    void findPendingSignup_있으면_제공자와_제안_닉네임() {
        putPending(LocalDateTime.now().plusMinutes(5));

        SocialSignupInfoResponse info = service.findPendingSignup(session);

        assertThat(info.provider()).isEqualTo("KAKAO");
        assertThat(info.suggestedNickname()).isEqualTo("카카오닉");
    }

    @Test
    void findPendingSignup_만료면_null이고_지운다_세션이_없어도_null() {
        putPending(LocalDateTime.now().minusSeconds(1));

        assertThat(service.findPendingSignup(session)).isNull();
        assertThat(session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE)).isNull();
        assertThat(service.findPendingSignup(null)).isNull();
    }

    // ===== signup =====

    @Test
    void signup_가입_대기가_없거나_만료면_SOCIAL_SIGNUP_EXPIRED() {
        assertDenied(() -> service.signup(request("여행자"), session), ErrorCode.SOCIAL_SIGNUP_EXPIRED);
        assertDenied(() -> service.signup(request("여행자"), null), ErrorCode.SOCIAL_SIGNUP_EXPIRED);

        putPending(LocalDateTime.now().minusSeconds(1));
        assertDenied(() -> service.signup(request("여행자"), session), ErrorCode.SOCIAL_SIGNUP_EXPIRED);
        verify(memberRepository, never()).saveAndFlush(any());
    }

    @Test
    void signup_성공하면_소셜_회원_칸_값과_returnTo_가입_대기는_지운다() {
        putPending(LocalDateTime.now().plusMinutes(5));
        given(memberRepository.findByProviderAndProviderUserIdForUpdate(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.empty());

        SocialLoginResult result = service.signup(request("여행자_1"), session);
        assertThat(result.restored()).isFalse();
        verifyNoInteractions(rejoinService, withdrawalCleanupService);

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberRepository).saveAndFlush(captor.capture());
        Member saved = captor.getValue();
        assertThat(saved.getProvider()).isEqualTo(Provider.KAKAO);
        assertThat(saved.getProviderUserId()).isEqualTo(PROVIDER_USER_ID);
        assertThat(saved.getNickname()).isEqualTo("여행자_1");
        assertThat(saved.getSystemRole()).isEqualTo(Member.SystemRole.USER);
        assertThat(saved.getStatus()).isEqualTo(Member.Status.ACTIVE);
        assertThat(saved.getEmailNormalized()).isNull();
        assertThat(saved.getPasswordHash()).isNull();
        // ACC-05-02 집 주소도 함께 저장
        assertThat(saved.getZipCode()).isEqualTo("04524");
        assertThat(saved.getAddress()).isEqualTo("서울 중구 세종대로 110");
        assertThat(saved.getAddressDetail()).isEqualTo("101동 202호");
        assertThat(result.member()).isSameAs(saved);
        assertThat(result.returnTo()).isEqualTo("/trips");
        assertThat(session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE)).isNull();
    }

    @Test
    void signup_같은_소셜_회원이_이미_있으면_새로_만들지_않고_그_회원() {
        putPending(LocalDateTime.now().plusMinutes(5));
        Member existing = socialMember(Member.Status.ACTIVE);
        given(memberRepository.findByProviderAndProviderUserIdForUpdate(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.of(existing));

        existing.changeHomeAddress("06236", "서울 강남구 테헤란로 1", null);

        SocialLoginResult result = service.signup(request("여행자"), session);

        assertThat(result.member()).isSameAs(existing);
        verify(memberRepository, never()).saveAndFlush(any());
        // 이미 있는 회원(같은 콜백 재처리)의 집 주소는 바꾸지 않는다 (ACC-05-02)
        assertThat(existing.getZipCode()).isEqualTo("06236");
        assertThat(existing.getAddress()).isEqualTo("서울 강남구 테헤란로 1");
        assertThat(existing.getAddressDetail()).isNull();
    }

    @Test
    void signup_탈퇴_336시간_직전_회원이면_비밀번호_없이_복원하고_restored_true() {
        putPending(LocalDateTime.now().plusMinutes(5));
        Member old = withdrawn(LocalDateTime.now().minusHours(336).plusMinutes(1));
        given(memberRepository.findByProviderAndProviderUserIdForUpdate(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.of(old));

        SocialLoginResult result = service.signup(request("다시온여행자"), session);

        assertThat(result.restored()).isTrue();
        assertThat(result.member()).isSameAs(old);
        assertThat(result.returnTo()).isEqualTo("/trips");
        ArgumentCaptor<HomeAddressRequest> home = ArgumentCaptor.forClass(HomeAddressRequest.class);
        verify(rejoinService).restore(eq(old), eq("다시온여행자"), home.capture(), org.mockito.ArgumentMatchers.isNull(),
                any(LocalDateTime.class));
        assertThat(home.getValue().zipCode()).isEqualTo("04524");
        verify(memberRepository, never()).saveAndFlush(any());
        verifyNoInteractions(withdrawalCleanupService);
        assertThat(session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE)).isNull();
    }

    @Test
    void signup_탈퇴_336시간_지난_회원이면_먼저_정리하고_새_회원() {
        putPending(LocalDateTime.now().plusMinutes(5));
        Member old = withdrawn(LocalDateTime.now().minusHours(336));
        given(memberRepository.findByProviderAndProviderUserIdForUpdate(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.of(old));

        SocialLoginResult result = service.signup(request("새여행자"), session);

        assertThat(result.restored()).isFalse();
        InOrder order = inOrder(withdrawalCleanupService, memberRepository);
        order.verify(withdrawalCleanupService).purgeWithinSignup(old);
        ArgumentCaptor<Member> saved = ArgumentCaptor.forClass(Member.class);
        order.verify(memberRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue()).isNotSameAs(old);
        assertThat(saved.getValue().getProviderUserId()).isEqualTo(PROVIDER_USER_ID);
        assertThat(result.member()).isSameAs(saved.getValue());
        verifyNoInteractions(rejoinService);
    }

    @Test
    void signup_동시_처리로_UQ_MEMBER_02_위반이면_다시_찾은_기존_회원() {
        putPending(LocalDateTime.now().plusMinutes(5));
        Member raced = socialMember(Member.Status.ACTIVE);
        given(memberRepository.findByProviderAndProviderUserIdForUpdate(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.empty());
        given(memberRepository.findByProviderAndProviderUserId(Provider.KAKAO, PROVIDER_USER_ID))
                .willReturn(Optional.of(raced));
        willThrow(uniqueViolation("UQ_MEMBER_02")).given(memberRepository).saveAndFlush(any());

        SocialLoginResult result = service.signup(request("여행자"), session);

        assertThat(result.member()).isSameAs(raced);
        assertThat(result.restored()).isFalse();
        verify(memberRepository, times(1)).findByProviderAndProviderUserId(Provider.KAKAO, PROVIDER_USER_ID);
        assertThat(raced.getZipCode()).isNull(); // 동시 가입으로 다시 찾은 회원의 주소도 바꾸지 않는다
    }

    @Test
    void signup_다른_제약_위반은_그대로_던진다() {
        putPending(LocalDateTime.now().plusMinutes(5));
        given(memberRepository.findByProviderAndProviderUserIdForUpdate(eq(Provider.KAKAO), anyString()))
                .willReturn(Optional.empty());
        DataIntegrityViolationException other = uniqueViolation("UQ_MEMBER_01");
        willThrow(other).given(memberRepository).saveAndFlush(any());

        assertThatThrownBy(() -> service.signup(request("여행자"), session)).isSameAs(other);
    }

    // ===== 엔티티·세션 속성 =====

    @Test
    void createSocialMember에_EMAIL이면_예외() {
        assertThatThrownBy(() -> Member.createSocialMember(Provider.EMAIL, "x", "여행자"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 세션_속성은_Java_직렬화로_저장_복원된다() throws Exception {
        PendingSignup pending = new PendingSignup(Provider.NAVER, "id", "닉", "/trips", LocalDateTime.now());
        OAuthState state = new OAuthState(Provider.NAVER, "hash", null, LocalDateTime.now());

        assertThat(roundTrip(pending)).isEqualTo(pending);
        assertThat(roundTrip(state)).isEqualTo(state);
    }

    // ===== ACC-06-04 네이버·구글 회원 탈퇴 확인 =====

    private static final Long WITHDRAW_MEMBER = 7L;
    private static final String NAVER_USER_ID = "naver-user-1";

    // 탈퇴 확인을 시작하고 인증 주소를 만들 때 넘긴 state 원문을 돌려준다
    private String startWithdrawal(List<Long> deleteTripIds) {
        given(oauthClient.buildAuthorizationUrl(eq(Provider.NAVER), anyString(), eq(true))).willReturn("https://auth.example/naver");
        assertThat(service.startWithdrawal(WITHDRAW_MEMBER, Provider.NAVER, deleteTripIds, request)).isEqualTo("https://auth.example/naver");
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(oauthClient).buildAuthorizationUrl(eq(Provider.NAVER), captor.capture(), eq(true));
        return captor.getValue();
    }

    private Member naverMember() {
        Member member = Member.createSocialMember(Provider.NAVER, NAVER_USER_ID, "네이버회원");
        ReflectionTestUtils.setField(member, "memberId", WITHDRAW_MEMBER);
        return member;
    }

    @Test
    void startWithdrawal은_탈퇴_목적_state와_탈퇴_대기만_세션에_두고_계정_고르기_주소를_준다() {
        startWithdrawal(List.of(10L, 20L));

        OAuthState saved = savedState();
        assertThat(saved.purposeOrLogin()).isEqualTo(OAuthService.Purpose.WITHDRAW);
        assertThat(saved.returnTo()).isNull();
        WithdrawPending pending = (WithdrawPending) session.getAttribute(OAuthService.WITHDRAW_PENDING_ATTRIBUTE);
        assertThat(pending.memberId()).isEqualTo(WITHDRAW_MEMBER);
        assertThat(pending.provider()).isEqualTo(Provider.NAVER);
        assertThat(pending.deleteTripIds()).containsExactly(10L, 20L);
        assertThat(pending.expiresAt()).isBetween(LocalDateTime.now().plusMinutes(9), LocalDateTime.now().plusMinutes(10));
        verifyNoInteractions(withdrawalService);
    }

    @Test
    void 탈퇴_확인_콜백이_같은_계정이면_세션의_삭제_여행으로_탈퇴하고_토큰을_결과에만_담는다() {
        String state = startWithdrawal(List.of(10L, 20L));
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.of(WITHDRAW_MEMBER));
        given(oauthClient.fetchProfileWithToken(Provider.NAVER, "code", state))
                .willReturn(new OAuthClient.ProfileWithToken(new OAuthProfile(NAVER_USER_ID, "닉"), "naver-access-token"));
        given(memberRepository.findById(WITHDRAW_MEMBER)).willReturn(Optional.of(naverMember()));

        SocialLoginResult result = service.callback(Provider.NAVER, "code", state, session);

        assertThat(result.isWithdrawn()).isTrue();
        assertThat(result.isSignupRequired()).isFalse();
        assertThat(result.member()).isNull();
        assertThat(result.withdrawn().memberId()).isEqualTo(WITHDRAW_MEMBER);
        assertThat(result.withdrawn().provider()).isEqualTo(Provider.NAVER);
        assertThat(result.withdrawn().accessToken()).isEqualTo("naver-access-token");
        assertThat(result.withdrawn().toString()).doesNotContain("naver-access-token");
        verify(withdrawalService).withdraw(WITHDRAW_MEMBER, List.of(10L, 20L));
        verify(oauthClient, never()).fetchProfile(any(), any(), any()); // 로그인 경로로 새지 않음
        assertThat(session.getAttribute(OAuthService.WITHDRAW_PENDING_ATTRIBUTE)).isNull();
        assertThat(session.getAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE)).isNull();
        assertThat(session.getAttribute(OAuthService.STATE_ATTRIBUTE)).isNull();
    }

    @Test
    void 탈퇴_확인_콜백이_다른_계정이면_WITHDRAWAL_ACCOUNT_MISMATCH이고_탈퇴하지_않는다() {
        String state = startWithdrawal(List.of());
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.of(WITHDRAW_MEMBER));
        given(oauthClient.fetchProfileWithToken(Provider.NAVER, "code", state))
                .willReturn(new OAuthClient.ProfileWithToken(new OAuthProfile("other-naver-user", null), "token"));
        given(memberRepository.findById(WITHDRAW_MEMBER)).willReturn(Optional.of(naverMember()));

        assertDenied(() -> service.callback(Provider.NAVER, "code", state, session), ErrorCode.WITHDRAWAL_ACCOUNT_MISMATCH);
        verifyNoInteractions(withdrawalService);
        assertThat(session.getAttribute(OAuthService.WITHDRAW_PENDING_ATTRIBUTE)).isNull(); // 한 번만 쓴다
    }

    @Test
    void 탈퇴_대기가_만료됐거나_없거나_로그인_회원이_다르면_WITHDRAWAL_CONFIRM_EXPIRED이고_제공자를_부르지_않는다() {
        // 만료
        String state = startWithdrawal(List.of());
        session.setAttribute(OAuthService.WITHDRAW_PENDING_ATTRIBUTE,
                new WithdrawPending(WITHDRAW_MEMBER, Provider.NAVER, List.of(), LocalDateTime.now().minusSeconds(1)));
        assertDenied(() -> service.callback(Provider.NAVER, "code", state, session), ErrorCode.WITHDRAWAL_CONFIRM_EXPIRED);

        // 탈퇴 대기 없음 (state만 남은 경우)
        session.setAttribute(OAuthService.STATE_ATTRIBUTE, new OAuthState(Provider.NAVER, authHasher.sha256Hex("s2"), null,
                LocalDateTime.now().plusMinutes(5), OAuthService.Purpose.WITHDRAW));
        assertDenied(() -> service.callback(Provider.NAVER, "code", "s2", session), ErrorCode.WITHDRAWAL_CONFIRM_EXPIRED);

        // 지금 로그인 회원이 탈퇴 대기 회원이 아님
        session.setAttribute(OAuthService.STATE_ATTRIBUTE, new OAuthState(Provider.NAVER, authHasher.sha256Hex("s3"), null,
                LocalDateTime.now().plusMinutes(5), OAuthService.Purpose.WITHDRAW));
        session.setAttribute(OAuthService.WITHDRAW_PENDING_ATTRIBUTE,
                new WithdrawPending(WITHDRAW_MEMBER, Provider.NAVER, List.of(), LocalDateTime.now().plusMinutes(5)));
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.of(99L));
        assertDenied(() -> service.callback(Provider.NAVER, "code", "s3", session), ErrorCode.WITHDRAWAL_CONFIRM_EXPIRED);

        verify(oauthClient, never()).fetchProfileWithToken(any(), any(), any());
        verifyNoInteractions(withdrawalService);
    }

    @Test
    void 탈퇴_중_예상하지_못한_실패는_WITHDRAWAL_INCOMPLETE() {
        String state = startWithdrawal(List.of(10L));
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.of(WITHDRAW_MEMBER));
        given(oauthClient.fetchProfileWithToken(Provider.NAVER, "code", state))
                .willReturn(new OAuthClient.ProfileWithToken(new OAuthProfile(NAVER_USER_ID, null), "token"));
        given(memberRepository.findById(WITHDRAW_MEMBER)).willReturn(Optional.of(naverMember()));
        willThrow(new IllegalStateException("boom")).given(withdrawalService).withdraw(WITHDRAW_MEMBER, List.of(10L));

        assertDenied(() -> service.callback(Provider.NAVER, "code", state, session), ErrorCode.WITHDRAWAL_INCOMPLETE);
    }

    @Test
    void 로그인_목적_state는_purpose가_LOGIN이고_예전에_저장된_null도_로그인으로_본다() {
        assertThat(new OAuthState(Provider.KAKAO, "h", null, LocalDateTime.now()).purposeOrLogin()).isEqualTo(OAuthService.Purpose.LOGIN);
        assertThat(new OAuthState(Provider.KAKAO, "h", null, LocalDateTime.now(), null).purposeOrLogin()).isEqualTo(OAuthService.Purpose.LOGIN);
    }


    // ===== 도우미 =====

    // start를 부르고 인증 주소를 만들 때 넘긴 state 원문을 돌려준다
    private String start(Provider provider, String returnTo) {
        given(oauthClient.isConfigured(provider)).willReturn(true);
        given(oauthClient.buildAuthorizationUrl(eq(provider), anyString())).willReturn("https://auth.example/authorize");
        String url = service.start(provider, returnTo, request);
        assertThat(url).isEqualTo("https://auth.example/authorize");
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(oauthClient, org.mockito.Mockito.atLeastOnce()).buildAuthorizationUrl(eq(provider), captor.capture());
        return captor.getValue();
    }

    private OAuthState savedState() {
        return (OAuthState) session.getAttribute(OAuthService.STATE_ATTRIBUTE);
    }

    private void putPending(LocalDateTime expiresAt) {
        session.setAttribute(OAuthService.PENDING_SIGNUP_ATTRIBUTE,
                new PendingSignup(Provider.KAKAO, PROVIDER_USER_ID, "카카오닉", "/trips", expiresAt));
    }

    private static SocialSignupRequest request(String nickname) {
        return new SocialSignupRequest(nickname, true,
                new HomeAddressRequest("04524", "서울 중구 세종대로 110", "101동 202호"));
    }

    private static Member socialMember(Member.Status status) {
        Member member = Member.createSocialMember(Provider.KAKAO, PROVIDER_USER_ID, "여행자");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }

    private static Member withdrawn(LocalDateTime deletedAt) {
        Member member = socialMember(Member.Status.ACTIVE);
        member.withdraw(deletedAt);
        return member;
    }

    private static DataIntegrityViolationException uniqueViolation(String name) {
        return new DataIntegrityViolationException("could not execute statement",
                new SQLIntegrityConstraintViolationException("ORA-00001: unique constraint (PLANMATE." + name + ") violated"));
    }

    private static Object roundTrip(Object value) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return in.readObject();
        }
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
