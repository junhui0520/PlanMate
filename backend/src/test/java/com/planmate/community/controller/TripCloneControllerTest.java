package com.planmate.community.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.community.dto.CloneCheckResponse;
import com.planmate.community.dto.CloneRequest;
import com.planmate.community.dto.CloneResponse;
import com.planmate.community.service.TripCloneService;

/**
 * PUB-07 내 여행으로 복제 주소 확인 (contracts/community.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(TripCloneController.class)
class TripCloneControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TripCloneService cloneService;

    @Test
    @WithMockUser
    void 복제_창_열기는_내_여행_n_3() throws Exception {
        given(cloneService.checkClonable(100L)).willReturn(new CloneCheckResponse(2, 3));

        mockMvc.perform(get("/api/community/posts/100/clone-check"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeTripCount").value(2))
                .andExpect(jsonPath("$.data.maxTripCount").value(3));
    }

    @Test
    @WithMockUser
    void 이미_3개면_B_문구로_409() throws Exception {
        given(cloneService.checkClonable(100L)).willThrow(new BusinessException(ErrorCode.TRIP_LIMIT_EXCEEDED));

        mockMvc.perform(get("/api/community/posts/100/clone-check"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("TRIP_LIMIT_EXCEEDED"));
    }

    @Test
    @WithMockUser
    void 복제_실행은_새_여행_ID() throws Exception {
        given(cloneService.cloneToMyTrip(eq(100L), any(CloneRequest.class))).willReturn(new CloneResponse(77L));

        mockMvc.perform(post("/api/community/posts/100/clone").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"k-1\",\"startDate\":\"2026-12-01\",\"peopleCount\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tripId").value(77));
    }

    @Test
    @WithMockUser
    void B_도시_ID가_없어_복제를_못_하면_500이_아니라_503과_기능정의서_문구() throws Exception {
        // TODO(B): 원래 여행 도시 ID를 읽을 함수가 생기면 이 경우는 생기지 않는다
        given(cloneService.cloneToMyTrip(eq(100L), any(CloneRequest.class)))
                .willThrow(new BusinessException(ErrorCode.CLONE_FAILED));

        mockMvc.perform(post("/api/community/posts/100/clone").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"k-1\",\"startDate\":\"2026-12-01\",\"peopleCount\":2}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.code").value("CLONE_FAILED"))
                .andExpect(jsonPath("$.message").value("여행을 복제하지 못했어요. 다시 시도해 주세요."));
    }

    @Test
    @WithMockUser
    void 인원이_21명이면_TRP_문구로_400_서비스는_안_부름() throws Exception {
        mockMvc.perform(post("/api/community/posts/100/clone").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"k-1\",\"startDate\":\"2026-12-01\",\"peopleCount\":21}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("여행 인원은 1~20 사이의 정수로 입력해 주세요."));
        verify(cloneService, never()).cloneToMyTrip(any(), any());
    }
}
