package com.planmate.member.controller;

import com.planmate.common.security.AccountStatusChecker;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.dto.HomeAddressResponse;
import com.planmate.member.service.HomeAddressLocator;
import com.planmate.member.service.HomeAddressService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ACC-05-02 내 정보 집 주소 API (contracts/member.yaml GET·PUT /api/members/me/home-address) */
@WebMvcTest(MemberController.class)
class MemberControllerTest {

    private static final Long MEMBER_ID = 7L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private HomeAddressService homeAddressService;

    @MockitoBean
    private HomeAddressLocator homeAddressLocator;

    @Test
    @WithMockUser
    void GET_집_주소가_있으면_세_값() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(homeAddressService.find(MEMBER_ID))
                .willReturn(Optional.of(new HomeAddressResponse("04524", "서울 중구 세종대로 110", null)));

        mockMvc.perform(get("/api/members/me/home-address"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.zipCode").value("04524"))
                .andExpect(jsonPath("$.data.address").value("서울 중구 세종대로 110"))
                .andExpect(jsonPath("$.data.addressDetail").isEmpty());
    }

    @Test
    @WithMockUser
    void GET_집_주소가_없으면_data_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(homeAddressService.find(MEMBER_ID)).willReturn(Optional.empty());

        mockMvc.perform(get("/api/members/me/home-address"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @WithMockUser
    void PUT_위치_확인_뒤_저장하고_저장한_값을_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(homeAddressService.save(eq(MEMBER_ID), any(HomeAddressRequest.class)))
                .willReturn(new HomeAddressResponse("04524", "서울 중구 세종대로 110", "101동"));

        putJson("{\"zipCode\":\"04524\",\"address\":\"서울 중구 세종대로 110\",\"addressDetail\":\" 101동 \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.zipCode").value("04524"))
                .andExpect(jsonPath("$.data.addressDetail").value("101동"))
                .andExpect(jsonPath("$.message").isEmpty());

        InOrder order = inOrder(homeAddressLocator, homeAddressService);
        ArgumentCaptor<HomeAddressRequest> located = ArgumentCaptor.forClass(HomeAddressRequest.class);
        order.verify(homeAddressLocator).requireLocated(located.capture());
        order.verify(homeAddressService).save(eq(MEMBER_ID), any(HomeAddressRequest.class));
        assertThat(located.getValue().addressDetail()).isEqualTo("101동");
    }

    @Test
    @WithMockUser
    void PUT_입력_오류는_400이고_위치_확인도_저장도_하지_않는다() throws Exception {
        putJson("{\"zipCode\":\" \",\"address\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("zipCode", "집 주소를 입력해 주세요."))
                .andExpect(fieldMessage("address", "집 주소를 입력해 주세요."))
                .andExpect(jsonPath("$.data.fieldErrors", hasSize(2)));
        putJson("{\"zipCode\":\"1234\",\"address\":\"서울\",\"addressDetail\":\"" + "가".repeat(201) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("zipCode", "입력값을 확인해 주세요."))
                .andExpect(fieldMessage("addressDetail", "입력값을 확인해 주세요."));

        verify(homeAddressLocator, never()).requireLocated(any());
        verify(homeAddressService, never()).save(any(), any());
    }

    private ResultActions putJson(String body) throws Exception {
        return mockMvc.perform(put("/api/members/me/home-address").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static ResultMatcher fieldMessage(String field, String message) {
        return jsonPath("$.data.fieldErrors[?(@.field == '" + field + "')].message").value(hasItem(message));
    }
}
