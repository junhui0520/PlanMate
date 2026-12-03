package com.planmate.auth.service;

import com.planmate.auth.client.OAuthClient;
import com.planmate.auth.client.OAuthClient.OAuthProfile;
import com.planmate.auth.dto.SocialSignupInfoResponse;
import com.planmate.auth.dto.SocialSignupRequest;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.repository.MemberRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 소셜 인증·기존 계정 로그인·최초 가입 (ACC-03-01·02).
 * - state와 가입 대기 정보는 서버 세션에만 둔다(D4, 소셜 인증 요청 테이블 없음). 둘 다 10분(D8).
 * - state는 해시로만 세션에 두고, 콜백에서 읽자마자 지운다(성공·실패 모두 일회용).
 * - 외부 HTTP 호출을 DB 트랜잭션 안에서 하지 않는다. 그래서 이 클래스에는 @Transactional이 없다
 *   (저장소 메서드가 각자 트랜잭션을 연다. saveAndFlush 실패 뒤 다시 찾기도 새 트랜잭션에서 한다).
 * - 이메일이 같아도 EMAIL 계정·다른 제공자 계정과 합치지 않는다(제공자 + 제공자 회원 ID로만 찾음).
 * 로그인 상태 만들기(세션 교체·CSRF 교체)는 컨트롤러가 LoginService.establishSession으로 한다.
 * state·인가 코드·제공자 회원 ID는 로그에 남기지 않는다.
 */
@Slf4j
@Service
public class OAuthService {

    /** 세션 속성: 진행 중인 소셜 인증 (OAuthState) */
    public static final String STATE_ATTRIBUTE = "PLANMATE_OAUTH_STATE";
    /** 세션 속성: 최초 가입 대기 (PendingSignup) */
    public static final String PENDING_SIGNUP_ATTRIBUTE = "PLANMATE_OAUTH_PENDING_SIGNUP";
    /** state 유효 시간 (D8) */
    static final Duration STATE_TTL = Duration.ofMinutes(10);
    /** 가입 대기 유효 시간 (D8) */
    static final Duration PENDING_SIGNUP_TTL = Duration.ofMinutes(10);

    private static final int STATE_BYTES = 32;
    private static final String SOCIAL_UNIQUE_INDEX = "UQ_MEMBER_02";
    // 돌아가면 안 되는 주소 (frontend useAuth.BLOCKED_RETURN_PATHS와 같음)
    private static final List<String> BLOCKED_RETURN_PATHS = List.of("/login", "/signup", "/oauth", "/password");

    private final OAuthClient oauthClient;
    private final MemberRepository memberRepository;
    private final AuthHasher authHasher;
    private final SecureRandom secureRandom = new SecureRandom();

    public OAuthService(OAuthClient oauthClient, MemberRepository memberRepository, AuthHasher authHasher) {
        this.oauthClient = oauthClient;
        this.memberRepository = memberRepository;
        this.authHasher = authHasher;
    }

    /**
     * (1) 소셜 인증 시작 (ACC-03-01 2). 키가 없는 제공자는 그 제공자만 실패.
     * 새 state(32바이트 난수, Base64 URL 패딩 없음)를 해시로 세션에 저장(이전 state는 덮어씀)하고 인증 주소를 돌려준다.
     * 세션은 키가 있을 때만 만든다(키 없는 제공자 시작은 빈 세션을 남기지 않음).
     */
    public String start(Provider provider, String returnTo, HttpServletRequest request) {
        if (!oauthClient.isConfigured(provider)) {
            throw loginFailed(provider, "NOT_CONFIGURED");
        }
        HttpSession session = request.getSession(true);
        byte[] random = new byte[STATE_BYTES];
        secureRandom.nextBytes(random);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(random);

        session.setAttribute(STATE_ATTRIBUTE, new OAuthState(provider, authHasher.sha256Hex(state),
                sanitizeReturnTo(returnTo), DateTimeUtil.now().plus(STATE_TTL)));
        return oauthClient.buildAuthorizationUrl(provider, state);
    }

    /**
     * (2) 소셜 인증 복귀 (ACC-03-01 3~5). 세션의 state는 읽자마자 지운다.
     * state 없음·제공자 다름·만료·불일치면 그 제공자의 *_LOGIN_FAILED.
     * 결과: 기존 ACTIVE 회원이면 그 회원(컨트롤러가 로그인 상태를 만듦), 처음이면 가입 대기를 세션에 저장(10분).
     */
    public SocialLoginResult callback(Provider provider, String code, String state, HttpSession session) {
        OAuthState saved = null;
        if (session != null) {
            saved = session.getAttribute(STATE_ATTRIBUTE) instanceof OAuthState value ? value : null;
            session.removeAttribute(STATE_ATTRIBUTE);
        }
        if (saved == null) {
            throw loginFailed(provider, "STATE_MISSING");
        }
        if (saved.provider() != provider) {
            throw loginFailed(provider, "STATE_PROVIDER_MISMATCH");
        }
        LocalDateTime now = DateTimeUtil.now();
        if (!now.isBefore(saved.expiresAt())) {
            throw loginFailed(provider, "STATE_EXPIRED");
        }
        if (!authHasher.matches(saved.stateHash(), authHasher.sha256Hex(state))) {
            throw loginFailed(provider, "STATE_MISMATCH");
        }

        OAuthProfile profile = oauthClient.fetchProfile(provider, code, state);
        Optional<Member> existing = memberRepository.findByProviderAndProviderUserId(provider, profile.providerUserId());
        if (existing.isPresent()) {
            return SocialLoginResult.loggedIn(requireActive(existing.get()), saved.returnTo());
        }
        session.setAttribute(PENDING_SIGNUP_ATTRIBUTE, new PendingSignup(provider, profile.providerUserId(),
                profile.nickname(), saved.returnTo(), now.plus(PENDING_SIGNUP_TTL)));
        return SocialLoginResult.signupRequired();
    }

    /** (3) 최초 가입 대기 정보 (ACC-03-02 1). 세션·대기 정보가 없거나 만료면 null(만료면 지움) */
    public SocialSignupInfoResponse findPendingSignup(HttpSession session) {
        PendingSignup pending = readPendingSignup(session);
        return pending == null ? null : new SocialSignupInfoResponse(pending.provider().name(), pending.suggestedNickname());
    }

    /**
     * (4) 소셜 최초 가입 완료 (ACC-03-02 3~4). 가입 대기가 없거나 만료면 SOCIAL_SIGNUP_EXPIRED.
     * 같은 제공자 회원이 이미 있으면(같은 콜백 재처리) 새로 만들지 않고 그 회원으로 로그인한다.
     * 동시 처리로 UQ_MEMBER_02를 위반하면 다시 찾아 그 회원을 돌려준다.
     */
    public SocialLoginResult signup(SocialSignupRequest request, HttpSession session) {
        PendingSignup pending = readPendingSignup(session);
        if (pending == null) {
            throw new BusinessException(ErrorCode.SOCIAL_SIGNUP_EXPIRED);
        }

        Optional<Member> existing = memberRepository.findByProviderAndProviderUserId(pending.provider(),
                pending.providerUserId());
        if (existing.isPresent()) {
            return completeSignup(session, requireActive(existing.get()), pending);
        }

        Member member = Member.createSocialMember(pending.provider(), pending.providerUserId(), request.nickname());
        // 집 주소(필수, ACC-05-02)는 새로 만드는 회원에만 넣는다. 이미 있는 회원(재처리·동시 가입)의 주소는 바꾸지 않는다
        HomeAddressRequest home = request.homeAddress();
        member.changeHomeAddress(home.zipCode(), home.address(), home.addressDetail());
        try {
            memberRepository.saveAndFlush(member);
        } catch (DataIntegrityViolationException e) {
            // 같은 소셜 계정의 동시 가입만 기존 회원으로 처리하고, 다른 제약 위반은 공통 처리(500)로 보낸다
            if (!isSocialUniqueViolation(e)) {
                throw e;
            }
            Member raced = memberRepository.findByProviderAndProviderUserId(pending.provider(), pending.providerUserId())
                    .orElseThrow(() -> e);
            return completeSignup(session, requireActive(raced), pending);
        }
        return completeSignup(session, member, pending);
    }

    // 가입 대기는 한 번만 쓴다 (로그인 상태를 만들 때 세션도 새로 바뀐다)
    private SocialLoginResult completeSignup(HttpSession session, Member member, PendingSignup pending) {
        session.removeAttribute(PENDING_SIGNUP_ATTRIBUTE);
        return SocialLoginResult.loggedIn(member, pending.returnTo());
    }

    // 탈퇴(2주 보관 중) 계정은 로그인 불가
    private static Member requireActive(Member member) {
        if (!member.isActive()) {
            // TODO(ACC-06·A-U02): 탈퇴 후 2주 안 재가입이면 여행까지 복원 — 지금은 이용 불가
            throw new BusinessException(ErrorCode.ACCOUNT_UNAVAILABLE);
        }
        return member;
    }

    private static PendingSignup readPendingSignup(HttpSession session) {
        if (session == null || !(session.getAttribute(PENDING_SIGNUP_ATTRIBUTE) instanceof PendingSignup pending)) {
            return null;
        }
        if (!DateTimeUtil.now().isBefore(pending.expiresAt())) {
            session.removeAttribute(PENDING_SIGNUP_ATTRIBUTE);
            return null;
        }
        return pending;
    }

    /**
     * 로그인 뒤 돌아갈 주소 (ACC-02-01·03-01, 결정 8). 규칙에 어긋나면 오류 없이 null.
     * frontend useAuth.resolveReturnTo와 같은 규칙 — 한쪽을 바꾸면 같이 바꿈.
     * '/'로 시작하는 서비스 안 주소만. '//'·'/\'(다른 사이트), 제어문자·역슬래시, 로그인·가입·소셜 복귀·비밀번호 화면은 거부.
     */
    private static String sanitizeReturnTo(String raw) {
        if (raw == null || !raw.startsWith("/") || raw.startsWith("//") || raw.startsWith("/\\")) {
            return null;
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '\\') {
                return null;
            }
        }
        String pathname = raw.split("[?#]", 2)[0];
        for (String blocked : BLOCKED_RETURN_PATHS) {
            if (pathname.equals(blocked) || pathname.startsWith(blocked + "/")) {
                return null;
            }
        }
        return raw;
    }

    // 원인 예외 메시지에 UQ_MEMBER_02가 있는지 (Oracle: ORA-00001 unique constraint (스키마.UQ_MEMBER_02) violated)
    private static boolean isSocialUniqueViolation(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.toUpperCase(Locale.ROOT).contains(SOCIAL_UNIQUE_INDEX)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    // 제공자 이름과 실패 종류만 기록
    private static BusinessException loginFailed(Provider provider, String reason) {
        log.warn("소셜 로그인 실패: provider={}, reason={}", provider, reason);
        return new BusinessException(OAuthClient.loginFailedCode(provider));
    }

    /** 소셜 인증·가입 결과. member가 null이면 최초 가입 필요(SIGNUP_REQUIRED) */
    public record SocialLoginResult(Member member, String returnTo) {

        static SocialLoginResult loggedIn(Member member, String returnTo) {
            return new SocialLoginResult(member, returnTo);
        }

        static SocialLoginResult signupRequired() {
            return new SocialLoginResult(null, null);
        }

        public boolean isSignupRequired() {
            return member == null;
        }
    }

    /** 세션 속성: 진행 중인 소셜 인증 (state는 SHA-256 hex로만 보관). Spring Session JDBC가 Java 직렬화로 저장한다 */
    record OAuthState(Provider provider, String stateHash, String returnTo, LocalDateTime expiresAt)
            implements Serializable {

        @Override
        public String toString() {
            return "OAuthState[provider=" + provider + ", stateHash=***, expiresAt=" + expiresAt + "]";
        }
    }

    /** 세션 속성: 최초 가입 대기. 제공자 회원 ID는 세션에만 두고 화면·로그에 내보내지 않는다 */
    record PendingSignup(Provider provider, String providerUserId, String suggestedNickname, String returnTo,
                         LocalDateTime expiresAt) implements Serializable {

        @Override
        public String toString() {
            return "PendingSignup[provider=" + provider + ", providerUserId=***, expiresAt=" + expiresAt + "]";
        }
    }
}
