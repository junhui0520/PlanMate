package com.planmate.participant.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.dto.ParticipantListResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** COL-03-01 GET /api/trips/{tripId}/participants (contracts/participant.yaml) */
@WebMvcTest(ParticipantController.class)
class ParticipantControllerTest {

    private static final Long MEMBER_ID = 2L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private ParticipantService participantService;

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
    void 참여자가_아니면_404() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(participantService.findParticipantList(12L, MEMBER_ID))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        mockMvc.perform(get("/api/trips/12/participants"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("RESOURCE_NOT_ACCESSIBLE"));
    }
}
