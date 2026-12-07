package com.planmate.auth.controller;

import com.planmate.auth.dto.LoginResponse;
import com.planmate.auth.dto.OAuthCallbackRequest;
import com.planmate.auth.dto.OAuthCallbackResponse;
import com.planmate.auth.dto.OAuthStartRequest;
import com.planmate.auth.dto.OAuthStartResponse;
import com.planmate.auth.dto.SocialSignupInfoResponse;
import com.planmate.auth.dto.SocialSignupRequest;
import com.planmate.auth.service.LoginService;
import com.planmate.auth.service.OAuthService;
import com.planmate.auth.service.OAuthService.SocialLoginResult;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.service.HomeAddressLocator;
import com.planmate.member.service.SocialUnlinkService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 소셜 인증·로그인·최초 가입 요청 받기 (ACC-03-01·02). /api/auth/**는 로그인 없이 쓰는 주소(SecurityConfig).
 * 제공자 경로 값은 kakao·naver·google(소문자)만. 그 밖의 값(apple·email 등)은 없는 주소(404 API_NOT_FOUND).
 * 흐름: POST start → 화면이 인증 주소로 이동 → 제공자가 화면 콜백 주소로 보냄 → POST callback
 *       → LOGGED_IN 또는 SIGNUP_REQUIRED → (가입이면) GET signup → POST signup → LOGGED_IN
 * 네이버·구글 회원 탈퇴 확인(ACC-06-04): POST /api/members/me/withdrawal이 탈퇴 목적 state를 두면 같은 callback이 WITHDRAWN을 준다.
 */
@RestController
@RequestMapping("/api/auth/oauth")
@RequiredArgsConstructor
public class OAuthController {

    // 경로에서 허용하는 제공자 (소문자만)
    private static final String PROVIDER_PATH = "{provider:kakao|naver|google}";

    private final OAuthService oauthService;
    private final LoginService loginService;
    private final HomeAddressLocator homeAddressLocator; // 가입 집 주소 위치 확인 (ACC-05-02)
    private final SocialUnlinkService socialUnlinkService; // ACC-06-04 탈퇴 뒤 소셜 연결 해제

    /** 소셜 인증 시작 (ACC-03-01). 키가 있을 때만 서비스가 세션을 만들어 state를 둔다 */
    @PostMapping("/" + PROVIDER_PATH + "/start")
    public ApiResponse<OAuthStartResponse> start(@PathVariable String provider,
                                                 @Valid @RequestBody(required = false) OAuthStartRequest request,
                                                 HttpServletRequest httpRequest) {
        String returnTo = request == null ? null : request.returnTo();
        String url = oauthService.start(toProvider(provider), returnTo, httpRequest);
        return ApiResponse.ok(new OAuthStartResponse(url));
    }

    /**
     * 소셜 인증 복귀 (ACC-03-01). 기존 정상 회원이면 세션을 새로 만들어 로그인,
     * 처음이거나 탈퇴 처리 중 회원이면 SIGNUP_REQUIRED(가입 화면에서 다시 가입하면 2주 안은 복원, A-U02)
     */
    @PostMapping("/" + PROVIDER_PATH + "/callback")
    public ApiResponse<OAuthCallbackResponse> callback(@PathVariable String provider,
                                                       @Valid @RequestBody OAuthCallbackRequest request,
                                                       HttpServletRequest httpRequest,
                                                       HttpServletResponse httpResponse) {
        SocialLoginResult result = oauthService.callback(toProvider(provider), request.code(), request.state(),
                httpRequest.getSession(false));
        if (result.isWithdrawn()) {
            // ACC-06-04 탈퇴 확인으로 탈퇴가 커밋됨: 세션 종료(WithdrawalController와 같은 순서) → 연결 해제(최대 3초) → 응답
            OAuthService.Withdrawn withdrawn = result.withdrawn();
            loginService.logout(httpRequest, httpResponse);
            loginService.endAllSessions(withdrawn.memberId(), httpRequest, httpResponse);
            WithdrawalJob.UnlinkStatus unlinkStatus = socialUnlinkService.unlinkAfterWithdrawal(
                    withdrawn.memberId(), withdrawn.provider(), withdrawn.accessToken());
            return ApiResponse.ok(OAuthCallbackResponse.withdrawn(unlinkStatus.name()));
        }
        if (result.isSignupRequired()) {
            return ApiResponse.ok(OAuthCallbackResponse.signupRequired());
        }
        LoginResponse member = loginService.establishSession(result.member(), httpRequest, httpResponse);
        return ApiResponse.ok(OAuthCallbackResponse.loggedIn(member, result.returnTo()));
    }

    /** 최초 가입 대기 정보 (ACC-03-02). 없거나 만료면 data null. 세션을 새로 만들지 않는다 */
    @GetMapping("/signup")
    public ApiResponse<SocialSignupInfoResponse> signupInfo(HttpServletRequest httpRequest) {
        return ApiResponse.ok(oauthService.findPendingSignup(httpRequest.getSession(false)));
    }

    /**
     * 소셜 최초 가입 완료 (ACC-03-02). 가입 뒤 바로 로그인된 상태.
     * 집 주소 위치 확인(ACC-05-02)을 먼저 하고 가입 대기를 확인한다. 실패하면 회원을 만들지 않는다.
     */
    @PostMapping("/signup")
    public ApiResponse<OAuthCallbackResponse> signup(@Valid @RequestBody SocialSignupRequest request,
                                                     HttpServletRequest httpRequest,
                                                     HttpServletResponse httpResponse) {
        homeAddressLocator.requireLocated(request.homeAddress());
        SocialLoginResult result = oauthService.signup(request, httpRequest.getSession(false));
        LoginResponse member = loginService.establishSession(result.member(), httpRequest, httpResponse);
        // restored: 탈퇴 후 2주 안 재가입이라 탈퇴 전 회원·여행을 복원했는지 (A-U02)
        return ApiResponse.ok(OAuthCallbackResponse.loggedIn(member, result.returnTo(), result.restored()));
    }

    // 경로 값 → 제공자. 매핑 정규식이 먼저 거르지만 한 번 더 막는다
    private static Provider toProvider(String path) {
        return switch (path) {
            case "kakao" -> Provider.KAKAO;
            case "naver" -> Provider.NAVER;
            case "google" -> Provider.GOOGLE;
            default -> throw new BusinessException(ErrorCode.API_NOT_FOUND);
        };
    }
}
