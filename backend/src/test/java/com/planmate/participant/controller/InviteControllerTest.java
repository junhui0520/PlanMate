package com.planmate.participant.controller;

import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.exception.GlobalExceptionHandler;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import com.planmate.participant.dto.InviteInfoResponse;
import com.planmate.participant.dto.InviteJoinResponse;
import com.planmate.participant.dto.InviteLinkResponse;
import com.planmate.participant.service.InviteService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 초대 API (contracts/participant.yaml). 실제 SecurityConfig를 불러 초대 정보만 비회원에게 열렸는지까지 확인한다.
 * - COL-01-01·02 GET·POST /api/trips/{tripId}/invite, DELETE /api/trips/{tripId}/invite/{inviteId}
 * - COL-02-01·02 POST /api/invites/preview(공개), POST /api/invites/join
 */
@WebMvcTest(InviteController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, GlobalExceptionHandler.class})
class InviteControllerTest {

    private static final Long MEMBER_ID = 7L;
    private static final String TOKEN = "A".repeat(43); // 시험용 값

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private InviteService inviteService;

    // ===== COL-01 소유자

    @Test
    @WithMockUser
    void GET_지금_링크() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(inviteService.findLink(12L, MEMBER_ID)).willReturn(new InviteLinkResponse(31L,
                "http://localhost:5173/invite/" + TOKEN, LocalDateTime.of(2026, 12, 11, 9, 0), false));

        mockMvc.perform(get("/api/trips/12/invite"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.inviteId").value(31))
                .andExpect(jsonPath("$.data.inviteUrl").value("http://localhost:5173/invite/" + TOKEN))
                .andExpect(jsonPath("$.data.expiresAt").value("2026-12-11T09:00:00"))
                .andExpect(jsonPath("$.data.expired").value(false));
    }

    @Test
    @WithMockUser
    void GET_링크가_없으면_data_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(inviteService.findLink(12L, MEMBER_ID)).willReturn(null);

        mockMvc.perform(get("/api/trips/12/invite"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @WithMockUser
    void POST_발급_소유자가_아니면_403() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(inviteService.issue(12L, MEMBER_ID)).willThrow(new BusinessException(ErrorCode.INVITE_OWNER_ONLY));

        mockMvc.perform(post("/api/trips/12/invite").with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("INVITE_OWNER_ONLY"))
                .andExpect(jsonPath("$.message").value("소유자만 초대할 수 있어요."));
    }

    @Test
    @WithMockUser
    void DELETE_폐기() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(delete("/api/trips/12/invite/31").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(inviteService).revoke(12L, 31L, MEMBER_ID);
    }

    @Test
    void 소유자_API는_비회원이면_401() throws Exception {
        mockMvc.perform(get("/api/trips/12/invite")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/trips/12/invite").with(csrf())).andExpect(status().isUnauthorized());
    }

    // ===== COL-02 초대받은 사람

    @Test
    void 초대_정보는_비회원도_부를_수_있고_제목만_받는다() throws Exception {
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.empty());
        given(inviteService.preview(TOKEN, Optional.empty())).willReturn(InviteInfoResponse.guest("도쿄 3박 4일"));

        mockMvc.perform(postJson("/api/invites/preview", "{\"token\":\"" + TOKEN + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tripTitle").value("도쿄 3박 4일"))
                .andExpect(jsonPath("$.data.cityName").isEmpty())
                .andExpect(jsonPath("$.data.ownerNickname").isEmpty())
                .andExpect(jsonPath("$.data.joined").value(false));
    }

    @Test
    void 쓸_수_없는_링크는_404_INVITE_UNAVAILABLE이고_응답에_토큰이_없다() throws Exception {
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.empty());
        given(inviteService.preview(TOKEN, Optional.empty()))
                .willThrow(new BusinessException(ErrorCode.INVITE_UNAVAILABLE));

        MvcResult result = mockMvc.perform(postJson("/api/invites/preview", "{\"token\":\"" + TOKEN + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("INVITE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message")
                        .value("초대 링크가 만료되었거나 사용할 수 없어요. 소유자에게 새 링크를 요청해 주세요."))
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(TOKEN);
    }

    @Test
    void 토큰이_비었으면_400이고_서비스를_부르지_않는다() throws Exception {
        mockMvc.perform(postJson("/api/invites/preview", "{\"token\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(inviteService, never()).preview(any(), any());
    }

    @Test
    @WithMockUser
    void 참여하면_여행_ID를_준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(inviteService.join(TOKEN, MEMBER_ID)).willReturn(new InviteJoinResponse(12L, true));

        mockMvc.perform(postJson("/api/invites/join", "{\"token\":\"" + TOKEN + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tripId").value(12))
                .andExpect(jsonPath("$.data.joined").value(true));
    }

    @Test
    @WithMockUser
    void 참여_정원이_차면_409() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(inviteService.join(TOKEN, MEMBER_ID)).willThrow(new BusinessException(ErrorCode.PARTICIPANT_FULL));

        mockMvc.perform(postJson("/api/invites/join", "{\"token\":\"" + TOKEN + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("PARTICIPANT_FULL"))
                .andExpect(jsonPath("$.message").value("여행 참여 인원이 가득 찼어요."));
    }

    @Test
    void 참여는_비회원이면_401() throws Exception {
        mockMvc.perform(postJson("/api/invites/join", "{\"token\":\"" + TOKEN + "\"}"))
                .andExpect(status().isUnauthorized());
        verify(inviteService, never()).join(any(), any());
    }

    private static org.springframework.test.web.servlet.RequestBuilder postJson(String url, String body) {
        return post(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
