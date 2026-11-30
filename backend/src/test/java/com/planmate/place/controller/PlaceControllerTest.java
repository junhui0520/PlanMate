package com.planmate.place.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.dto.PlaceSearchRequest;
import com.planmate.place.dto.PlaceSearchResponse;
import com.planmate.place.dto.PlaceSuggestion;
import com.planmate.place.dto.RecommendedStayResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.place.service.PlaceSearchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PLC-01-01 장소 검색·자동완성 API 확인 (contracts/place.yaml).
 * 응답 모양·오류 변환만 본다. 검색 규칙은 PlaceSearchServiceSearchTest에서 본다.
 */
@WebMvcTest(PlaceController.class)
class PlaceControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PlaceSearchService placeSearchService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private PlaceDetailService placeDetailService;

    @Test
    @WithMockUser
    void 검색_결과를_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        PlaceResponse place = new PlaceResponse(Provider.KAKAO, "26338954", "스타벅스 서울시청점", "서울 중구 세종대로 110",
                new BigDecimal("37.5665300"), new BigDecimal("126.9779400"), Category.CAFE,
                LocalDateTime.of(2026, 11, 30, 10, 15, 30));
        given(placeSearchService.search(new PlaceSearchRequest(12L, "카페", "2", null, null), MEMBER_ID))
                .willReturn(new PlaceSearchResponse(List.of(new PlaceSearchResponse.Item(place, 5L, false)), "3"));

        mockMvc.perform(get("/api/places/search").param("tripId", "12").param("q", "카페").param("cursor", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.places[0].place.provider").value("KAKAO"))
                .andExpect(jsonPath("$.data.places[0].place.placeId").value("26338954"))
                .andExpect(jsonPath("$.data.places[0].place.category").value("CAFE"))
                .andExpect(jsonPath("$.data.places[0].distanceMeters").value(5))
                .andExpect(jsonPath("$.data.places[0].farFromCenter").value(false))
                .andExpect(jsonPath("$.data.nextCursor").value("3"));
    }

    @Test
    @WithMockUser
    void 결과_없음은_빈_배열이고_nextCursor는_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(placeSearchService.search(any(), any())).willReturn(new PlaceSearchResponse(List.of(), null));

        mockMvc.perform(get("/api/places/search").param("tripId", "12").param("q", "없는장소"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.places").isEmpty())
                .andExpect(jsonPath("$.data.nextCursor").value(nullValue()));
    }

    @Test
    @WithMockUser
    void 조회_실패는_502() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(placeSearchService.search(any(), any())).willThrow(new BusinessException(ErrorCode.PLACE_SEARCH_FAILED));

        mockMvc.perform(get("/api/places/search").param("tripId", "12").param("q", "카페"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.data.code").value("PLACE_SEARCH_FAILED"));
    }

    @Test
    @WithMockUser
    void 호출_한도_초과는_429() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(placeSearchService.search(any(), any()))
                .willThrow(new BusinessException(ErrorCode.PLACE_SEARCH_RATE_LIMITED));

        mockMvc.perform(get("/api/places/search").param("tripId", "12").param("q", "카페"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.data.code").value("PLACE_SEARCH_RATE_LIMITED"));
    }

    @Test
    @WithMockUser
    void 여행_ID가_숫자가_아니면_400이고_서비스를_부르지_않는다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(get("/api/places/search").param("tripId", "abc").param("q", "카페"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        then(placeSearchService).should(never()).search(any(), any());
    }

    @Test
    @WithMockUser
    void 자동완성_후보를_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(placeSearchService.autocomplete(12L, "도쿄", "3f2b8c1e-aaaa-bbbb-cccc-1234567890ab", MEMBER_ID))
                .willReturn(List.of(new PlaceSuggestion(Provider.GOOGLE, "ChIJCewJkL2LGGAR3Qmk0vCTGkg",
                        "도쿄 타워", null)));

        mockMvc.perform(get("/api/places/autocomplete").param("tripId", "12").param("q", "도쿄")
                        .param("sessionToken", "3f2b8c1e-aaaa-bbbb-cccc-1234567890ab"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].provider").value("GOOGLE"))
                .andExpect(jsonPath("$.data[0].mainText").value("도쿄 타워"))
                .andExpect(jsonPath("$.data[0].secondaryText").value(nullValue()));
    }

    @Test
    @WithMockUser
    void 권장_체류시간_목록을_카테고리_순서대로_돌려준다() throws Exception {
        given(placeDetailService.getRecommendedStays()).willReturn(List.of(
                new RecommendedStayResponse(Category.ATTRACTION, 180),
                new RecommendedStayResponse(Category.LODGING, null)));

        mockMvc.perform(get("/api/places/recommended-stays"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].category").value("ATTRACTION"))
                .andExpect(jsonPath("$.data[0].stayMinutes").value(180))
                .andExpect(jsonPath("$.data[1].category").value("LODGING"))
                .andExpect(jsonPath("$.data[1].stayMinutes").value(nullValue()));
    }
}
