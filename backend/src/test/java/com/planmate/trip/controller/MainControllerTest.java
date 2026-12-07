package com.planmate.trip.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.MainResponse;
import com.planmate.trip.service.MainService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TRP-02-03 메인 화면 API 확인 (contracts/trip.yaml GET /api/main).
 */
@WebMvcTest(MainController.class)
class MainControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MainService mainService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @Test
    @WithMockUser
    void 다가오는_여행을_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(mainService.getMain(MEMBER_ID)).willReturn(new MainResponse(new MainResponse.UpcomingTrip(12L, "도쿄 여행",
                "도쿄", "Tokyo", "JP", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 23), 4, Role.OWNER, false, 8,
                null, null, null, null)));

        mockMvc.perform(get("/api/main"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.upcomingTrip.tripId").value(12))
                .andExpect(jsonPath("$.data.upcomingTrip.cityNameEn").value("Tokyo"))
                .andExpect(jsonPath("$.data.upcomingTrip.countryCode").value("JP"))
                .andExpect(jsonPath("$.data.upcomingTrip.daysLeft").value(8))
                .andExpect(jsonPath("$.data.upcomingTrip.traveling").value(false));
    }

    @Test
    @WithMockUser
    void 다가오는_여행이_없으면_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(mainService.getMain(MEMBER_ID)).willReturn(new MainResponse(null));

        mockMvc.perform(get("/api/main"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.upcomingTrip").isEmpty());
    }

    @Test
    @WithMockUser
    void 로그인_회원이_아니면_401() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willThrow(new BusinessException(ErrorCode.LOGIN_REQUIRED));

        mockMvc.perform(get("/api/main"))
                .andExpect(status().isUnauthorized());
    }
}
