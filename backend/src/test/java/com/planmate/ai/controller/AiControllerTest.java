package com.planmate.ai.controller;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.service.AiRecommendService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.schedule.entity.Visit.PinType;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** AIT-01-01·AIT-02 추천 요청 API 확인 (contracts/ai.yaml). 응답 모양·오류 변환만 본다. 규칙은 서비스 시험 */
@WebMvcTest(AiController.class)
class AiControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AiRecommendService aiRecommendService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    private final AiPlanResponse plan = new AiPlanResponse(
            AiPlanResponse.Status.NEEDS_CONFIRM,
            Trip.TravelMode.TRANSIT_WALK,
            List.of(new AiPlanResponse.Day(1, LocalDate.of(2026, 12, 21), List.of(
                    new AiPlanResponse.PlannedVisit(null, "10:00", 180, PinType.NONE, 12, true,
                            new AiPlanResponse.Place(301L, Provider.KAKAO, "kakao-1", "경복궁", "서울 종로구",
                                    new BigDecimal("37.5796"), new BigDecimal("126.9770"), Category.ATTRACTION, true))))),
            List.of(),
            List.of(new AiPlanResponse.Warning(AiPlanResponse.WarningType.OPENING_HOURS_UNKNOWN, 1, 301L, null)),
            0,
            new AiPlanResponse.TravelTotal(40, 32),
            List.of(new AiPlanResponse.BaseVisit(501L, 3)));

    @Test
    @WithMockUser
    void 조건을_받아_추천안을_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRecommendService.recommend(eq(12L), eq(MEMBER_ID), any(AiConditionRequest.class))).willReturn(plan);

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"travelMode":"TRANSIT_WALK","density":"NORMAL",
                                 "activityStart":"09:00","activityEnd":"22:00",
                                 "arrivalPlace":null,"arrivalTime":"10:30",
                                 "departurePlace":null,"departureTime":null,
                                 "lodgingPlace":{"provider":"KAKAO","placeId":"hotel-1","placeName":"숙소","address":null,
                                                 "lat":37.566,"lng":126.978,"category":"LODGING"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("NEEDS_CONFIRM"))
                .andExpect(jsonPath("$.data.days[0].date").value("2026-12-21"))
                .andExpect(jsonPath("$.data.days[0].visits[0].startTime").value("10:00"))
                .andExpect(jsonPath("$.data.days[0].visits[0].pinType").value("NONE"))
                .andExpect(jsonPath("$.data.days[0].visits[0].travelConfirmed").value(true))
                .andExpect(jsonPath("$.data.days[0].visits[0].place.candidateId").value(301))
                .andExpect(jsonPath("$.data.warnings[0].type").value("OPENING_HOURS_UNKNOWN"))
                .andExpect(jsonPath("$.data.travelTotal.recommendedOrderMinutes").value(32))
                .andExpect(jsonPath("$.data.baseline[0].visitId").value(501))
                .andExpect(jsonPath("$.data.baseline[0].version").value(3));

        ArgumentCaptor<AiConditionRequest> captor = ArgumentCaptor.forClass(AiConditionRequest.class);
        then(aiRecommendService).should().recommend(eq(12L), eq(MEMBER_ID), captor.capture());
        assertThat(captor.getValue().density()).isEqualTo(AiConditionRequest.Density.NORMAL);
        assertThat(captor.getValue().arrivalTime()).isEqualTo("10:30");
        assertThat(captor.getValue().lodgingPlace().placeId()).isEqualTo("hotel-1");
        assertThat(captor.getValue().lodgingPlace().category()).isEqualTo(Category.LODGING);
    }

    @Test
    @WithMockUser
    void 조건_오류는_칸별_문구와_함께_400() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRecommendService.recommend(eq(12L), eq(MEMBER_ID), any(AiConditionRequest.class)))
                .willThrow(new BusinessException(ErrorCode.INVALID_INPUT,
                        List.of(new FieldErrorData("activityEnd", "활동 종료 시각은 시작 시각보다 늦어야 해요."))));

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"travelMode":"CAR","density":"RELAXED","activityStart":"22:00","activityEnd":"09:00"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("activityEnd"))
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("활동 종료 시각은 시작 시각보다 늦어야 해요."));
    }

    @Test
    @WithMockUser
    void 공동_후보가_없으면_409와_안내_문구() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRecommendService.recommend(eq(12L), eq(MEMBER_ID), any(AiConditionRequest.class)))
                .willThrow(new BusinessException(ErrorCode.AI_NO_CANDIDATES));

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"travelMode":"TRANSIT_WALK","density":"NORMAL","activityStart":"09:00","activityEnd":"22:00"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("AI_NO_CANDIDATES"))
                .andExpect(jsonPath("$.message").value("추천할 후보 장소를 먼저 추가해 주세요."));
    }

    @Test
    @WithMockUser
    void 밀도_같은_정해진_값이_아니면_입력값_오류() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"travelMode":"TRANSIT_WALK","density":"VERY_PACKED","activityStart":"09:00","activityEnd":"22:00"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
    }
}
