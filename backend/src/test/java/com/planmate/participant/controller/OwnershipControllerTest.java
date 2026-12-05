package com.planmate.participant.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.OwnershipTransferResponse;
import com.planmate.participant.service.OwnershipService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** COL-05 소유권 이전 API (contracts/participant.yaml) */
@WebMvcTest(OwnershipController.class)
class OwnershipControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private OwnershipService ownershipService;

    @Test
    @WithMockUser
    void 지금_요청이_있으면_내용_없으면_data_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(7L);
        given(ownershipService.findPending(14L, 7L)).willReturn(new OwnershipTransferResponse(50L, 1L, "지은", 7L, "민수",
                LocalDateTime.of(2026, 12, 7, 14, 5), OwnershipTransferResponse.Direction.RECEIVED));

        mockMvc.perform(get("/api/trips/14/ownership-transfer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value(50))
                .andExpect(jsonPath("$.data.fromNickname").value("지은"))
                .andExpect(jsonPath("$.data.expiresAt").value("2026-12-07T14:05:00"))
                .andExpect(jsonPath("$.data.direction").value("RECEIVED"));

        given(ownershipService.findPending(15L, 7L)).willReturn(null);
        mockMvc.perform(get("/api/trips/15/ownership-transfer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @WithMockUser
    void 요청은_대상_회원_ID를_받고_없으면_400() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        given(ownershipService.request(14L, 7L, 1L)).willReturn(new OwnershipTransferResponse(50L, 1L, "지은", 7L, "민수",
                LocalDateTime.of(2026, 12, 7, 14, 5), OwnershipTransferResponse.Direction.SENT));

        mockMvc.perform(post("/api/trips/14/ownership-transfer").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetMemberId\":7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.direction").value("SENT"));

        mockMvc.perform(post("/api/trips/14/ownership-transfer").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
    }

    @Test
    @WithMockUser
    void 편집_참여자가_아니면_400_대기가_있으면_409() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        willThrow(new BusinessException(ErrorCode.TRANSFER_EDITOR_ONLY)).given(ownershipService).request(14L, 8L, 1L);
        willThrow(new BusinessException(ErrorCode.TRANSFER_PENDING_EXISTS)).given(ownershipService).request(14L, 7L, 1L);

        mockMvc.perform(post("/api/trips/14/ownership-transfer").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetMemberId\":8}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("편집 참여자에게만 소유권을 이전할 수 있어요."));
        mockMvc.perform(post("/api/trips/14/ownership-transfer").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetMemberId\":7}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("진행 중인 이전 요청이 있어요."));
    }

    @Test
    @WithMockUser
    void 수락_거절_취소는_요청_ID_주소() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(7L);

        mockMvc.perform(post("/api/ownership-transfers/50/accept").with(csrf())).andExpect(status().isOk());
        mockMvc.perform(post("/api/ownership-transfers/51/reject").with(csrf())).andExpect(status().isOk());
        mockMvc.perform(post("/api/ownership-transfers/52/cancel").with(csrf())).andExpect(status().isOk());

        verify(ownershipService).accept(50L, 7L);
        verify(ownershipService).reject(51L, 7L);
        verify(ownershipService).cancel(52L, 7L);
    }

    @Test
    @WithMockUser
    void 수락이_만료와_겹치면_409_TRANSFER_EXPIRED_취소가_겹치면_ALREADY_RESOLVED() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(7L);
        willThrow(new BusinessException(ErrorCode.TRANSFER_EXPIRED)).given(ownershipService).accept(50L, 7L);
        willThrow(new BusinessException(ErrorCode.TRANSFER_ALREADY_RESOLVED)).given(ownershipService).cancel(50L, 7L);

        mockMvc.perform(post("/api/ownership-transfers/50/accept").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("TRANSFER_EXPIRED"))
                .andExpect(jsonPath("$.message").value("이전 요청이 만료되었거나 취소됐어요."));
        mockMvc.perform(post("/api/ownership-transfers/50/cancel").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 처리된 이전 요청이에요. 최신 상태를 확인해 주세요."));
    }

    @Test
    @WithMockUser
    void CSRF_없으면_처리하지_않는다() throws Exception {
        mockMvc.perform(post("/api/ownership-transfers/50/accept")).andExpect(status().isForbidden());
        verify(ownershipService, never()).accept(any(), any());
    }
}
