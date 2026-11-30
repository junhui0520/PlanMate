package com.planmate.trip.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripPeriodService;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TRP-02-02 여행 상세 진입 API 확인 (contracts/trip.yaml GET /api/trips/{tripId}).
 * 응답 모양·오류 변환만 본다. 권한 규칙은 TripServiceDetailTest에서 본다.
 */
@WebMvcTest(TripController.class)
class TripControllerDetailTest {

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
    void 여행_정보를_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        CityResponse tokyo = new CityResponse(3L, "도쿄", "Tokyo", "JP", "Asia/Tokyo", "+09:00",
                City.MapProvider.GOOGLE, new BigDecimal("35.6764000"), new BigDecimal("139.6500000"));
        LocalDate start = LocalDate.of(2026, 12, 20);
        given(tripService.getDetail(12L, MEMBER_ID)).willReturn(new TripDetailResponse(12L, "도쿄 가족여행", tokyo,
                start, start.plusDays(1), 4, Trip.TravelMode.TRANSIT_WALK, Role.EDITOR,
                List.of(new TripDetailResponse.Day(1, start), new TripDetailResponse.Day(2, start.plusDays(1)))));

        mockMvc.perform(get("/api/trips/12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tripId").value(12))
                .andExpect(jsonPath("$.data.city.timezone").value("Asia/Tokyo"))
                .andExpect(jsonPath("$.data.city.mapProvider").value("GOOGLE"))
                .andExpect(jsonPath("$.data.travelMode").value("TRANSIT_WALK"))
                .andExpect(jsonPath("$.data.myRole").value("EDITOR"))
                .andExpect(jsonPath("$.data.days[1].dayNo").value(2))
                .andExpect(jsonPath("$.data.days[1].dayDate").value("2026-12-21"));
    }

    @Test
    @WithMockUser
    void 들어갈_수_없는_여행이면_404_RESOURCE_NOT_ACCESSIBLE() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(tripService.getDetail(12L, MEMBER_ID)).willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        mockMvc.perform(get("/api/trips/12"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("RESOURCE_NOT_ACCESSIBLE"));
    }

    @Test
    @WithMockUser
    void 여행_ID가_숫자가_아니면_입력값_오류() throws Exception {
        mockMvc.perform(get("/api/trips/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        then(tripService).should(never()).getDetail(any(), any());
    }

    @Test
    @WithMockUser
    void 생성_가능_확인_주소는_상세로_가지_않는다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(get("/api/trips/creation-check"))
                .andExpect(status().isOk());
        then(tripService).should(never()).getDetail(any(), any());
    }
}