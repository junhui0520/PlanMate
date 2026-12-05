package com.planmate.member.controller;

import com.planmate.auth.service.LoginService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.member.dto.WithdrawalImpactResponse;
import com.planmate.member.service.WithdrawalService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ACC-06-01·03 /api/members/me/withdrawal (contracts/member.yaml) */
@WebMvcTest(WithdrawalController.class)
class WithdrawalControllerTest {

    private static final String CONFIRM = "{\"confirmText\":\"탈퇴하는 것에 동의합니다.\",\"deleteTripIds\":[21]}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private WithdrawalService withdrawalService;

    @MockitoBean
    private LoginService loginService;

    @Test
    @WithMockUser
    void 영향_조회() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(5L);
        given(withdrawalService.findImpact(5L)).willReturn(new WithdrawalImpactResponse(List.of(
                new WithdrawalImpactResponse.Trip(21L, "도쿄", "ACTIVE", 2, null))));

        mockMvc.perform(get("/api/members/me/withdrawal"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.trips[0].tripId").value(21))
                .andExpect(jsonPath("$.data.trips[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.trips[0].participantCount").value(2));
    }

    @Test
    @WithMockUser
    void 탈퇴_확정_뒤_이_기기_로그아웃과_모든_세션_종료() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(5L);

        mockMvc.perform(post("/api/members/me/withdrawal").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        InOrder order = inOrder(withdrawalService, loginService);
        order.verify(withdrawalService).withdraw(5L, List.of(21L));
        order.verify(loginService).logout(any(), any());
        order.verify(loginService).endAllSessions(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 확인_문구가_다르면_400_INVALID_INPUT과_필드_오류_문구() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(5L);

        mockMvc.perform(post("/api/members/me/withdrawal").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmText\":\"탈퇴하는 것에 동의합니다\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("confirmText"))
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("확인 문구를 입력해 주세요."));
        verify(withdrawalService, never()).withdraw(any(), any());
    }

    @Test
    @WithMockUser
    void 미처리_소유_여행이면_409_정의서_문구_세션은_그대로() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(5L);
        willThrow(new BusinessException(ErrorCode.WITHDRAWAL_TRIPS_UNRESOLVED)).given(withdrawalService).withdraw(any(), any());

        mockMvc.perform(post("/api/members/me/withdrawal").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("아직 처리하지 않은 소유 여행이 있어요."));
        verify(loginService, never()).endAllSessions(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 정리_중_예상_못한_실패는_500_WITHDRAWAL_INCOMPLETE() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(5L);
        willThrow(new CannotAcquireLockException("lock")).given(withdrawalService).withdraw(any(), any());

        mockMvc.perform(post("/api/members/me/withdrawal").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.data.code").value("WITHDRAWAL_INCOMPLETE"))
                .andExpect(jsonPath("$.message").value("탈퇴 처리가 아직 완료되지 않았어요. 처리를 확인하고 있어요."));
        verify(loginService, never()).logout(any(), any());
    }
}
