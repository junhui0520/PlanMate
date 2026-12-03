package com.planmate.ai.controller;

import com.planmate.ai.dto.AiApplyRequest;
import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiProgressResponse;
import com.planmate.ai.dto.AiRecommendRequest;
import com.planmate.ai.service.AiApplyService;
import com.planmate.ai.service.AiRequestService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.schedule.dto.TimetableResponse;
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
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** AIT-01-01·AIT-02 추천 요청, AIT-07-01 간격·생성 중 단계, AIT-06-01 추천 적용 API 확인 (contracts/ai.yaml). 응답 모양·오류 변환만 본다. 규칙은 서비스 시험 */
@WebMvcTest(AiController.class)
class AiControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AiRequestService aiRequestService;

    @MockitoBean
    private AiApplyService aiApplyService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    private final AiPlanResponse plan = new AiPlanResponse(
            AiPlanResponse.Status.NEEDS_CONFIRM,
            Trip.TravelMode.TRANSIT_WALK,
            List.of(new AiPlanResponse.Day(1, LocalDate.of(2026, 12, 21), List.of(
                    new AiPlanResponse.PlannedVisit(null, "10:00", 180, PinType.NONE, 12, true,
                            new AiPlanResponse.Place(301L, Provider.KAKAO, "kakao-1", "경복궁", "서울 종로구",
                                    new BigDecimal("37.5796"), new BigDecimal("126.9770"), Category.ATTRACTION, true))),
                    "필수 방문인 경복궁을 오전에 먼저 둘러봐요.")),
            List.of(),
            List.of(new AiPlanResponse.Warning(AiPlanResponse.WarningType.OPENING_HOURS_UNKNOWN, 1, 301L, null)),
            0,
            new AiPlanResponse.TravelTotal(40, 32, 30),
            List.of(new AiPlanResponse.BaseVisit(501L, 3)),
            2);

    @Test
    @WithMockUser
    void 조건을_받아_추천안을_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRequestService.recommend(eq(12L), eq(MEMBER_ID), any(AiRecommendRequest.class))).willReturn(plan);

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"rec-1",
                                 "condition":{"travelMode":"TRANSIT_WALK","density":"NORMAL",
                                   "activityStart":"09:00","activityEnd":"22:00",
                                   "arrivalPlace":null,"arrivalTime":"10:30",
                                   "departurePlace":null,"departureTime":null,
                                   "lodgingPlace":{"provider":"KAKAO","placeId":"hotel-1","placeName":"숙소","address":null,
                                                   "lat":37.566,"lng":126.978,"category":"LODGING"}}}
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
                .andExpect(jsonPath("$.data.travelTotal.serverOrderMinutes").value(30))
                .andExpect(jsonPath("$.data.days[0].reason").value("필수 방문인 경복궁을 오전에 먼저 둘러봐요."))
                .andExpect(jsonPath("$.data.baseline[0].visitId").value(501))
                .andExpect(jsonPath("$.data.baseline[0].version").value(3))
                .andExpect(jsonPath("$.data.repeatVisitsRemoved").value(2));

        ArgumentCaptor<AiRecommendRequest> captor = ArgumentCaptor.forClass(AiRecommendRequest.class);
        then(aiRequestService).should().recommend(eq(12L), eq(MEMBER_ID), captor.capture());
        assertThat(captor.getValue().requestKey()).isEqualTo("rec-1");
        AiConditionRequest condition = captor.getValue().condition();
        assertThat(condition.density()).isEqualTo(AiConditionRequest.Density.NORMAL);
        assertThat(condition.arrivalTime()).isEqualTo("10:30");
        assertThat(condition.lodgingPlace().placeId()).isEqualTo("hotel-1");
        assertThat(condition.lodgingPlace().category()).isEqualTo(Category.LODGING);
    }

    @Test
    @WithMockUser
    void 조건_오류는_칸별_문구와_함께_400() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRequestService.recommend(eq(12L), eq(MEMBER_ID), any(AiRecommendRequest.class)))
                .willThrow(new BusinessException(ErrorCode.INVALID_INPUT,
                        List.of(new FieldErrorData("activityEnd", "활동 종료 시각은 시작 시각보다 늦어야 해요."))));

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"rec-2",
                                 "condition":{"travelMode":"CAR","density":"RELAXED","activityStart":"22:00","activityEnd":"09:00"}}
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
        given(aiRequestService.recommend(eq(12L), eq(MEMBER_ID), any(AiRecommendRequest.class)))
                .willThrow(new BusinessException(ErrorCode.AI_NO_CANDIDATES));

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"rec-3",
                                 "condition":{"travelMode":"TRANSIT_WALK","density":"NORMAL","activityStart":"09:00","activityEnd":"22:00"}}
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
                                {"requestKey":"rec-4",
                                 "condition":{"travelMode":"TRANSIT_WALK","density":"VERY_PACKED","activityStart":"09:00","activityEnd":"22:00"}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
    }

    @Test
    @WithMockUser
    void 같은_회원이_1분_안에_다시_요청하면_429와_남은_초() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRequestService.recommend(eq(12L), eq(MEMBER_ID), any(AiRecommendRequest.class)))
                .willThrow(new BusinessException(ErrorCode.AI_REQUEST_TOO_SOON, Duration.ofMillis(29_200)));

        mockMvc.perform(post("/api/trips/12/ai/recommendations").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"rec-5",
                                 "condition":{"travelMode":"CAR","density":"NORMAL","activityStart":"09:00","activityEnd":"22:00"}}
                                """))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.data.code").value("AI_REQUEST_TOO_SOON"))
                .andExpect(jsonPath("$.message").value("1분에 한 번만 추천받을 수 있어요. n초 뒤에 다시 시도해 주세요."));
    }

    @Test
    @WithMockUser
    void 생성_중_지금_단계를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiRequestService.progress(12L, MEMBER_ID, "rec-6"))
                .willReturn(new AiProgressResponse(AiProgressResponse.Step.TRAVEL));

        mockMvc.perform(get("/api/trips/12/ai/recommendations/progress").param("requestKey", "rec-6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.step").value("TRAVEL"));
    }

    @Test
    @WithMockUser
    void 받은_추천안을_다시_보내_적용하고_최신_시간표를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiApplyService.apply(eq(12L), eq(MEMBER_ID), any(AiApplyRequest.class)))
                .willReturn(new TimetableResponse(12L, List.of(new TimetableResponse.Day(1, LocalDate.of(2026, 12, 21), List.of()))));

        mockMvc.perform(post("/api/trips/12/ai/apply").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"apply-1","confirmed":true,
                                 "plan":{"status":"NEEDS_CONFIRM","travelMode":"TRANSIT_WALK",
                                   "days":[{"dayNo":1,"date":"2026-12-21","visits":[
                                     {"visitId":null,"startTime":"10:00","stayMinutes":180,"pinType":"NONE","travelMinutes":12,
                                      "travelConfirmed":true,
                                      "place":{"candidateId":301,"provider":"KAKAO","placeId":"kakao-1","placeName":"경복궁",
                                               "address":"서울 종로구","lat":37.5796,"lng":126.977,"category":"ATTRACTION","required":true}}]}],
                                   "unplacedPlaces":[],
                                   "warnings":[{"type":"OPENING_HOURS_UNKNOWN","dayNo":1,"candidateId":301,"visitId":null}],
                                   "requiredMissing":0,
                                   "travelTotal":{"defaultOrderMinutes":40,"recommendedOrderMinutes":32,"serverOrderMinutes":32},
                                   "baseline":[{"visitId":501,"version":3}],
                                   "repeatVisitsRemoved":0}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tripId").value(12))
                .andExpect(jsonPath("$.data.days[0].dayNo").value(1));

        ArgumentCaptor<AiApplyRequest> captor = ArgumentCaptor.forClass(AiApplyRequest.class);
        then(aiApplyService).should().apply(eq(12L), eq(MEMBER_ID), captor.capture());
        assertThat(captor.getValue().requestKey()).isEqualTo("apply-1");
        assertThat(captor.getValue().confirmed()).isTrue();
        assertThat(captor.getValue().plan().days().getFirst().visits().getFirst().place().candidateId()).isEqualTo(301L);
        assertThat(captor.getValue().plan().baseline()).containsExactly(new AiPlanResponse.BaseVisit(501L, 3));
    }

    @Test
    @WithMockUser
    void 오래된_추천은_409와_다시_추천_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(aiApplyService.apply(eq(12L), eq(MEMBER_ID), any(AiApplyRequest.class)))
                .willThrow(new BusinessException(ErrorCode.AI_PLAN_OUTDATED));

        mockMvc.perform(post("/api/trips/12/ai/apply").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"apply-2","confirmed":false,
                                 "plan":{"status":"DONE","travelMode":"CAR","days":[],"unplacedPlaces":[],"warnings":[],
                                   "requiredMissing":0,"travelTotal":{"defaultOrderMinutes":0,"recommendedOrderMinutes":0,"serverOrderMinutes":0},
                                   "baseline":[],"repeatVisitsRemoved":0}}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("AI_PLAN_OUTDATED"))
                .andExpect(jsonPath("$.message").value("추천 이후 일정이 바뀌었어요. 다시 추천받아 주세요."));
    }
}
