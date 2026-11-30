package com.planmate.trip.controller;

import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.dto.TripPeriodChangeRequest;
import com.planmate.trip.dto.TripUpdateRequest;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripPeriodService;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TRP-03-01 여행 정보 수정(PATCH /api/trips/{tripId}), TRP-03-03 기간 변경(PUT /api/trips/{tripId}/period) API 확인.
 * 입력 검사(@Valid)·응답 모양만 본다. 규칙은 TripServiceEditTest·TripPeriodServiceTest에서 본다.
 */
@WebMvcTest(TripController.class)
class TripControllerEditTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TripService tripService;

    @MockitoBean
    private TripPeriodService tripPeriodService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @Test
    @WithMockUser
    void 정보를_고치면_바뀐_여행_정보를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(tripService.updateInfo(eq(12L), eq(MEMBER_ID), any(TripUpdateRequest.class))).willReturn(detail("새 제목", 5));

        mockMvc.perform(patch("/api/trips/12").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"새 제목\",\"peopleCount\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("새 제목"))
                .andExpect(jsonPath("$.data.peopleCount").value(5));
    }

    @Test
    @WithMockUser
    void 제목이_공백뿐이면_제목_입력_안내() throws Exception {
        mockMvc.perform(patch("/api/trips/12").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \",\"peopleCount\":5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("title"))
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("여행 제목을 입력해 주세요."));
        then(tripService).should(never()).updateInfo(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 기간을_바꾸면_새_일차가_담긴_여행_정보를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(tripPeriodService.changePeriod(eq(12L), eq(MEMBER_ID), any(TripPeriodChangeRequest.class)))
                .willReturn(detail("도쿄 여행", 4));

        mockMvc.perform(put("/api/trips/12/period").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startDate\":\"2026-12-25\",\"endDate\":\"2026-12-26\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days[0].dayDate").value("2026-12-25"));
    }

    @Test
    @WithMockUser
    void 기간에_날짜가_없으면_입력값_오류() throws Exception {
        mockMvc.perform(put("/api/trips/12/period").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startDate\":\"2026-12-25\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        then(tripPeriodService).should(never()).changePeriod(any(), any(), any());
    }

    private TripDetailResponse detail(String title, int people) {
        CityResponse tokyo = new CityResponse(3L, "도쿄", "Tokyo", "JP", "Asia/Tokyo", "+09:00",
                City.MapProvider.GOOGLE, new BigDecimal("35.6764000"), new BigDecimal("139.6500000"));
        LocalDate start = LocalDate.of(2026, 12, 25);
        return new TripDetailResponse(12L, title, tokyo, start, start.plusDays(1), people, Trip.TravelMode.TRANSIT_WALK,
                Role.OWNER, List.of(new TripDetailResponse.Day(1, start), new TripDetailResponse.Day(2, start.plusDays(1))));
    }
}
