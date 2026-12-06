package com.planmate.trip.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.TripListResponse;
import com.planmate.trip.dto.TripSearchRequest;
import com.planmate.trip.service.TripPeriodService;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TRP-02-01 내 여행 목록 API 확인 (contracts/trip.yaml GET /api/trips).
 * 매개변수 전달·로그인 확인·응답 모양만 본다. 목록 규칙은 TripServiceListTest에서 본다.
 */
@WebMvcTest(TripController.class)
class TripControllerListTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TripService tripService;

    @MockitoBean
    private TripPeriodService tripPeriodService; // 컨트롤러가 들고 있어서 가짜로 둠 (이 테스트에서는 안 씀)

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @Test
    @WithMockUser
    void 목록을_공통_페이지_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        TripListResponse card = new TripListResponse(12L, "도쿄 가족여행", "도쿄",
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 23), 4, Role.OWNER, false,
                PostShareStatusResponse.Status.PUBLIC, 7L, "Tokyo", "JP", "Asia/Tokyo", "+09:00");
        given(tripService.getMyTrips(any(), eq(MEMBER_ID)))
                .willReturn(new PageResponse<>(List.of(card), 0, 10, 1, 1, false));

        mockMvc.perform(get("/api/trips"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].tripId").value(12))
                .andExpect(jsonPath("$.data.content[0].cityName").value("도쿄"))
                .andExpect(jsonPath("$.data.content[0].startDate").value("2026-12-20"))
                .andExpect(jsonPath("$.data.content[0].myRole").value("OWNER"))
                .andExpect(jsonPath("$.data.content[0].traveling").value(false))
                .andExpect(jsonPath("$.data.content[0].shareStatus").value("PUBLIC"))
                .andExpect(jsonPath("$.data.content[0].publicPostId").value(7))
                .andExpect(jsonPath("$.data.content[0].cityNameEn").value("Tokyo"))
                .andExpect(jsonPath("$.data.content[0].utcOffset").value("+09:00"))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @WithMockUser
    void 탭_검색어_이어_받기_값을_서비스로_넘긴다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(tripService.getMyTrips(any(), eq(MEMBER_ID)))
                .willReturn(new PageResponse<>(List.of(), 1, 10, 0, 0, false));

        mockMvc.perform(get("/api/trips")
                        .param("tab", "UPCOMING")
                        .param("q", "도쿄")
                        .param("after", "12")
                        .param("page", "1"))
                .andExpect(status().isOk());

        ArgumentCaptor<TripSearchRequest> captor = ArgumentCaptor.forClass(TripSearchRequest.class);
        then(tripService).should().getMyTrips(captor.capture(), eq(MEMBER_ID));
        assertThat(captor.getValue()).isEqualTo(new TripSearchRequest("UPCOMING", "도쿄", 12L, 1));
    }

    @Test
    @WithMockUser
    void 로그인_회원이_아니면_401_LOGIN_REQUIRED() throws Exception {
        given(accountStatusChecker.requireLoginMemberId())
                .willThrow(new BusinessException(ErrorCode.LOGIN_REQUIRED));

        mockMvc.perform(get("/api/trips"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.code").value("LOGIN_REQUIRED"));
        then(tripService).should(never()).getMyTrips(any(), any());
    }

    @Test
    @WithMockUser
    void 이어_받기_값이_숫자가_아니면_입력값_오류() throws Exception {
        mockMvc.perform(get("/api/trips").param("after", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        then(tripService).should(never()).getMyTrips(any(), any());
    }
}