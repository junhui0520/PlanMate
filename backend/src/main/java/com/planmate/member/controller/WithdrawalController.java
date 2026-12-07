package com.planmate.member.controller;

import com.planmate.auth.client.OAuthClient;
import com.planmate.auth.service.LoginService;
import com.planmate.auth.service.OAuthService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.member.dto.WithdrawalImpactResponse;
import com.planmate.member.dto.WithdrawalRequest;
import com.planmate.member.dto.WithdrawalResponse;
import com.planmate.member.entity.Member.Provider;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.service.SocialUnlinkService;
import com.planmate.member.service.WithdrawalService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 회원 탈퇴 (ACC-06-01 영향 조회, ACC-06-03 탈퇴 확정). 약속: contracts/member.yaml
 */
@Slf4j
@RestController
@RequestMapping("/api/members/me/withdrawal")
@RequiredArgsConstructor
public class WithdrawalController {

    private final AccountStatusChecker accountStatusChecker;
    private final WithdrawalService withdrawalService;
    private final LoginService loginService;
    private final OAuthClient oauthClient; // ACC-06-04 네이버·구글 키가 있는지
    private final OAuthService oauthService; // ACC-06-04 네이버·구글 탈퇴 확인 시작
    private final SocialUnlinkService socialUnlinkService; // ACC-06-04 탈퇴 뒤 소셜 연결 해제

    // ACC-06-01 내가 소유한 여행(활성·휴지통)과 처리 상태
    @GetMapping
    public ApiResponse<WithdrawalImpactResponse> impact() {
        return ApiResponse.ok(withdrawalService.findImpact(accountStatusChecker.requireLoginMemberId()));
    }

    /**
     * ACC-06-03 탈퇴 확정. 탈퇴 트랜잭션이 커밋된 뒤 이 기기 세션을 끝내고 그 회원의 다른 세션·실시간 연결도 모두 끊는다.
     * (탈퇴 회원은 '지금 로그인 회원'으로 보이지 않아 endAllSessions가 이 기기를 알아보지 못하므로 logout을 먼저 부른다)
     * 정리 중 예상하지 못한 실패는 트랜잭션이 모두 되돌린 뒤 WITHDRAWAL_INCOMPLETE로 알린다(다시 누를 수 있음).
     * 완료 안내("탈퇴가 완료됐어요.")와 메인 화면 이동은 화면이 한다.
     * ACC-06-04: 먼저 사전 검사. 네이버·구글 회원(키 있음)은 탈퇴하지 않고 PROVIDER_CHECK_REQUIRED + 제공자 인증 주소를 준다
     * (확인 뒤 OAuth callback이 탈퇴). 이메일·카카오 회원은 바로 탈퇴 → 세션 종료 → 연결 해제(최대 3초) → DONE + 해제 결과.
     */
    @PostMapping
    public ApiResponse<WithdrawalResponse> withdraw(@Valid @RequestBody WithdrawalRequest request,
                                                    HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        List<Long> deleteTripIds = request.deleteTripIdsOrEmpty();
        Provider provider = withdrawalService.precheck(memberId, deleteTripIds); // ACC-06-04 사전 검사 (바꾸는 것 없음)

        // ACC-06-04 네이버·구글 회원: 아직 탈퇴하지 않고 제공자 확인으로 (키가 없으면 막지 않고 바로 탈퇴 → 해제 대기)
        if ((provider == Provider.NAVER || provider == Provider.GOOGLE) && oauthClient.isConfigured(provider)) {
            String url = oauthService.startWithdrawal(memberId, provider, deleteTripIds, httpRequest);
            return ApiResponse.ok(WithdrawalResponse.providerCheckRequired(provider, url));
        }

        try {
            withdrawalService.withdraw(memberId, deleteTripIds);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("탈퇴 처리 실패로 되돌림: memberId={}, cause={}", memberId, e.getClass().getSimpleName(), e);
            throw new BusinessException(ErrorCode.WITHDRAWAL_INCOMPLETE);
        }
        loginService.logout(httpRequest, httpResponse);
        loginService.endAllSessions(memberId, httpRequest, httpResponse);
        // ACC-06-04 커밋·세션 종료 뒤 연결 해제 1번(카카오는 어드민 키, 최대 3초). 이메일 회원은 NOT_NEEDED
        WithdrawalJob.UnlinkStatus unlinkStatus = socialUnlinkService.unlinkAfterWithdrawal(memberId, provider, null);
        return ApiResponse.ok(WithdrawalResponse.done(provider, unlinkStatus));
    }
}
