package com.planmate.member.controller;

import com.planmate.auth.service.LoginService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.member.dto.WithdrawalImpactResponse;
import com.planmate.member.dto.WithdrawalRequest;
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
     */
    @PostMapping
    public ApiResponse<Void> withdraw(@Valid @RequestBody WithdrawalRequest request,
                                      HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        try {
            withdrawalService.withdraw(memberId, request.deleteTripIdsOrEmpty());
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("탈퇴 처리 실패로 되돌림: memberId={}, cause={}", memberId, e.getClass().getSimpleName(), e);
            throw new BusinessException(ErrorCode.WITHDRAWAL_INCOMPLETE);
        }
        loginService.logout(httpRequest, httpResponse);
        loginService.endAllSessions(memberId, httpRequest, httpResponse);
        return ApiResponse.ok();
    }
}
