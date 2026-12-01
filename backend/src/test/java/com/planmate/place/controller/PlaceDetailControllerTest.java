package com.planmate.place.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceDetailRequest;
import com.planmate.place.dto.PlaceDetailResponse;
import com.planmate.place.dto.PlaceDetailResponse.Status;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.service.PlaceDetailViewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** PLC-02-01 장소 상세 API 확인 (contracts/place.yaml). 응답 모양·오류 변환만 본다. 규칙은 PlaceDetailViewServiceTest */
@WebMvcTest(PlaceDetailController.class)
class PlaceDetailControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PlaceDetailViewService placeDetailViewService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @Test
    @WithMockUser
    void 상세를_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        PlaceResponse place = new PlaceResponse(Provider.KAKAO, "26338954", "스타벅스 서울시청점", "서울 중구 세종대로 110",
                new BigDecimal("37.5665300"), new BigDecimal("126.9779400"), Category.CAFE,
                LocalDateTime.of(2026, 12, 1, 20, 30, 0));
        given(placeDetailViewService.getDetail(new PlaceDetailRequest(12L, "KAKAO", "26338954", "스타벅스 서울시청점",
                new BigDecimal("37.56653"), new BigDecimal("126.97794"), "CAFE", null), MEMBER_ID))
                .willReturn(new PlaceDetailResponse(Status.OK, place, "1522-3232", null, null, null,
                        "https://place.map.kakao.com/26338954", 60, Provider.KAKAO));

        mockMvc.perform(get("/api/places/detail").param("tripId", "12").param("provider", "KAKAO")
                        .param("placeId", "26338954").param("name", "스타벅스 서울시청점")
                        .param("lat", "37.56653").param("lng", "126.97794").param("category", "CAFE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("OK"))
                .andExpect(jsonPath("$.data.place.placeId").value("26338954"))
                .andExpect(jsonPath("$.data.phone").value("1522-3232"))
                .andExpect(jsonPath("$.data.openingHours").value(nullValue()))
                .andExpect(jsonPath("$.data.closedDays").value(nullValue()))
                .andExpect(jsonPath("$.data.providerUrl").value("https://place.map.kakao.com/26338954"))
                .andExpect(jsonPath("$.data.recommendedStayMinutes").value(60))
                .andExpect(jsonPath("$.data.source").value("KAKAO"));
    }

    @Test
    @WithMockUser
    void 사라진_장소는_200에_GONE() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(placeDetailViewService.getDetail(any(), any()))
                .willReturn(new PlaceDetailResponse(Status.GONE, null, null, null, null, null, null, null, Provider.GOOGLE));

        mockMvc.perform(get("/api/places/detail").param("tripId", "13").param("provider", "GOOGLE")
                        .param("placeId", "ChIJ-gone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("GONE"))
                .andExpect(jsonPath("$.data.place").value(nullValue()));
    }

    @Test
    @WithMockUser
    void 조회_실패는_502() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(placeDetailViewService.getDetail(any(), any()))
                .willThrow(new BusinessException(ErrorCode.PLACE_SEARCH_FAILED));

        mockMvc.perform(get("/api/places/detail").param("tripId", "13").param("provider", "GOOGLE")
                        .param("placeId", "ChIJ-tokyo-tower"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.code").value("PLACE_SEARCH_FAILED"));
    }
}
