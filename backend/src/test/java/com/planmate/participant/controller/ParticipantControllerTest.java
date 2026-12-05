package com.planmate.participant.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.ParticipantListResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantLeaveService;
import com.planmate.participant.service.ParticipantService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** COL-03-01 목록·COL-03-02 역할 변경·COL-04-01 나가기·COL-04-02 내보내기 /api/trips/{tripId}/participants (contracts/participant.yaml) */
@WebMvcTest(ParticipantController.class)
class ParticipantControllerTest {

    private static final Long MEMBER_ID = 2L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private ParticipantService participantService;

    @MockitoBean
    private ParticipantLeaveService participantLeaveService;

    @Test
    @WithMockUser
    void 참여자_목록() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(participantService.findParticipantList(12L, MEMBER_ID)).willReturn(new ParticipantListResponse(2, List.of(
                new ParticipantListResponse.Item(1L, "지은", "지은 (1)", TripMember.Role.OWNER, false),
                new ParticipantListResponse.Item(2L, "지은", "지은 (2)", TripMember.Role.VIEWER, true))));

        mockMvc.perform(get("/api/trips/12/participants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(2))
                .andExpect(jsonPath("$.data.participants[0].memberId").value(1))
                .andExpect(jsonPath("$.data.participants[0].displayName").value("지은 (1)"))
                .andExpect(jsonPath("$.data.participants[0].role").value("OWNER"))
                .andExpect(jsonPath("$.data.participants[1].me").value(true))
                .andExpect(jsonPath("$.data.participants[1].email").doesNotExist());
    }

    @Test
    @WithMockUser
    void 역할_변경은_저장한_뒤_바뀐_목록을_준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        given(participantService.findParticipantList(12L, 1L)).willReturn(new ParticipantListResponse(1, List.of(
                new ParticipantListResponse.Item(7L, "하늘", "하늘", TripMember.Role.EDITOR, false))));

        mockMvc.perform(patch("/api/trips/12/participants/7/role").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"EDITOR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.participants[0].role").value("EDITOR"));
        InOrder order = inOrder(participantService);
        order.verify(participantService).changeRole(12L, 7L, TripMember.Role.EDITOR, 1L);
        order.verify(participantService).findParticipantList(12L, 1L);
    }

    @Test
    @WithMockUser
    void 역할_값이_없거나_모르는_값이면_400_INVALID_INPUT() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);

        mockMvc.perform(patch("/api/trips/12/participants/7/role").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        mockMvc.perform(patch("/api/trips/12/participants/7/role").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(participantService, never()).changeRole(any(), any(), any(), any());
    }

    @Test
    @WithMockUser
    void OWNER로_바꾸려_하면_400_ROLE_OWNER_VIA_TRANSFER() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        willThrow(new BusinessException(ErrorCode.ROLE_OWNER_VIA_TRANSFER))
                .given(participantService).changeRole(12L, 7L, TripMember.Role.OWNER, 1L);

        mockMvc.perform(patch("/api/trips/12/participants/7/role").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"OWNER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("ROLE_OWNER_VIA_TRANSFER"))
                .andExpect(jsonPath("$.message").value("소유권은 이전 메뉴에서 변경해 주세요."));
    }

    @Test
    @WithMockUser
    void 나가기는_me_경로로_내보내기와_다르게_처리한다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(delete("/api/trips/12/participants/me").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(participantLeaveService).leave(12L, MEMBER_ID);
        verify(participantLeaveService, never()).kick(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 소유자가_나가려_하면_409_OWNER_CANNOT_LEAVE() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        willThrow(new BusinessException(ErrorCode.OWNER_CANNOT_LEAVE)).given(participantLeaveService).leave(12L, 1L);

        mockMvc.perform(delete("/api/trips/12/participants/me").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("OWNER_CANNOT_LEAVE"));
    }

    @Test
    @WithMockUser
    void 내보내기는_처리한_뒤_바뀐_목록을_주고_이미_없으면_409() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(1L);
        given(participantService.findParticipantList(12L, 1L)).willReturn(new ParticipantListResponse(1, List.of(
                new ParticipantListResponse.Item(1L, "지은", "지은", TripMember.Role.OWNER, true))));

        mockMvc.perform(delete("/api/trips/12/participants/7").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1));
        verify(participantLeaveService).kick(12L, 7L, 1L);

        willThrow(new BusinessException(ErrorCode.PARTICIPANT_ALREADY_LEFT))
                .given(participantLeaveService).kick(12L, 8L, 1L);
        mockMvc.perform(delete("/api/trips/12/participants/8").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("PARTICIPANT_ALREADY_LEFT"))
                .andExpect(jsonPath("$.message").value("이미 참여가 종료된 회원이에요."));
    }

    @Test
    @WithMockUser
    void 참여자가_아니면_404() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(participantService.findParticipantList(12L, MEMBER_ID))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        mockMvc.perform(get("/api/trips/12/participants"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("RESOURCE_NOT_ACCESSIBLE"));
    }
}
