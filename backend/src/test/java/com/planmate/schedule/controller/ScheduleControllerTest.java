package com.planmate.schedule.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.entity.RouteSegment;
import com.planmate.schedule.dto.ChangedMarksResponse;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.Visit.PinType;
import com.planmate.schedule.service.ScheduleSaveService;
import com.planmate.schedule.service.ScheduleService;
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
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SCH-01-01 시간표 조회, SCH-06-01 일정 저장 API 확인 (contracts/schedule.yaml).
 */
@WebMvcTest(ScheduleController.class)
class ScheduleControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ScheduleService scheduleService;

    @MockitoBean
    private ScheduleSaveService scheduleSaveService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    private final TimetableResponse schedule = new TimetableResponse(12L, List.of(
            new TimetableResponse.Day(1, LocalDate.of(2026, 12, 20), List.of(
                    new TimetableResponse.VisitItem(501L, 301L, "10:00", 90, PinType.TIME, 3,
                            new TimetableResponse.Place(Provider.KAKAO, "kakao-1", "성산일출봉", "제주 서귀포시",
                                    new BigDecimal("33.4580000"), new BigDecimal("126.9420000"), Category.ATTRACTION, true),
                            new TimetableResponse.Memo("일출 보기", MEMBER_ID, LocalDateTime.of(2026, 11, 30, 14, 5), 2))), List.of()),
            new TimetableResponse.Day(2, LocalDate.of(2026, 12, 21), List.of(), List.of())));

    @Test
    @WithMockUser
    void 시간표를_일차별로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleService.getSchedule(12L, MEMBER_ID, null)).willReturn(schedule);

        mockMvc.perform(get("/api/trips/12/schedule"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days[0].dayNo").value(1))
                .andExpect(jsonPath("$.data.days[0].date").value("2026-12-20"))
                .andExpect(jsonPath("$.data.days[0].visits[0].startTime").value("10:00"))
                .andExpect(jsonPath("$.data.days[0].visits[0].pinType").value("TIME"))
                .andExpect(jsonPath("$.data.days[0].visits[0].place.placeName").value("성산일출봉"))
                .andExpect(jsonPath("$.data.days[0].visits[0].memo.content").value("일출 보기"))
                .andExpect(jsonPath("$.data.days[1].visits").isEmpty());
    }

    @Test
    @WithMockUser
    void 바뀐_항목_점_ID를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleService.getChangedMarks(12L, MEMBER_ID))
                .willReturn(new ChangedMarksResponse(List.of(502L), List.of(301L)));

        mockMvc.perform(get("/api/trips/12/schedule/changes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.visitIds[0]").value(502))
                .andExpect(jsonPath("$.data.candidateIds[0]").value(301));
    }

    @Test
    @WithMockUser
    void 보고_있는_일차를_넘기면_서비스에_전달한다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleService.getSchedule(12L, MEMBER_ID, 2)).willReturn(schedule);

        mockMvc.perform(get("/api/trips/12/schedule").param("dayNo", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tripId").value(12));
    }

    @Test
    @WithMockUser
    void 편집_동작을_저장하고_최신_시간표를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleSaveService.save(eq(12L), eq(MEMBER_ID), any(ScheduleSaveRequest.class))).willReturn(schedule);

        mockMvc.perform(post("/api/trips/12/schedule").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"req-1","changes":[
                                  {"type":"ADD","candidateId":301,"dayNo":1},
                                  {"type":"UPDATE","visitId":501,"startTime":"11:00","releasePin":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days[0].visits[0].visitId").value(501));

        ArgumentCaptor<ScheduleSaveRequest> captor = ArgumentCaptor.forClass(ScheduleSaveRequest.class);
        then(scheduleSaveService).should().save(eq(12L), eq(MEMBER_ID), captor.capture());
        assertThat(captor.getValue().changes()).containsExactly(
                new ScheduleSaveRequest.Change(ScheduleSaveRequest.Change.Type.ADD, null, 301L, 1, null, null, null, null, null),
                new ScheduleSaveRequest.Change(ScheduleSaveRequest.Change.Type.UPDATE, 501L, null, null, "11:00", null, null, true, null));
    }

    @Test
    @WithMockUser
    void 요청_식별값이나_변경이_없으면_입력값_오류() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(post("/api/trips/12/schedule").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"","changes":[]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
    }

    @Test
    @WithMockUser
    void 형식_오류면_문제_항목_목록을_준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleSaveService.save(eq(12L), eq(MEMBER_ID), any(ScheduleSaveRequest.class)))
                .willThrow(new BusinessException(ErrorCode.SCHEDULE_INVALID,
                        List.of(new FieldErrorData("changes[0]", "방문시간은 5분 단위로 입력해 주세요."))));

        mockMvc.perform(post("/api/trips/12/schedule").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"req-1","changes":[{"type":"ADD","candidateId":301,"dayNo":1,"startTime":"10:03"}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("SCHEDULE_INVALID"))
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("changes[0]"))
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("방문시간은 5분 단위로 입력해 주세요."));
    }

    @Test
    @WithMockUser
    void 고정_오류는_409() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleSaveService.save(eq(12L), eq(MEMBER_ID), any(ScheduleSaveRequest.class)))
                .willThrow(new BusinessException(ErrorCode.VISIT_PINNED,
                        List.of(new FieldErrorData("changes[0]", "고정을 해제한 뒤 삭제할 수 있어요."))));

        mockMvc.perform(post("/api/trips/12/schedule").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestKey":"req-2","changes":[{"type":"DELETE","visitId":501}]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("다른 참여자가 고정한 일정이 있어 저장하지 못했어요. 표시된 일정을 확인해 주세요."))
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("changes[0]"));
    }

    @Test
    @WithMockUser
    void 다시_조회하면_경로_확인_중을_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(scheduleService.refreshSegment(12L, MEMBER_ID, 501L)).willReturn(new RouteSegmentResponse(501L, 502L,
                RouteSegment.Provider.KAKAO, "kakao-1", "kakao-2", RouteSegment.TravelMode.TRANSIT_WALK,
                RouteSegmentResponse.Status.CHECKING, null, null, List.of(), null, null, null, null, null, null, false));

        mockMvc.perform(post("/api/trips/12/schedule/segments/501/refresh").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fromVisitId").value(501))
                .andExpect(jsonPath("$.data.status").value("CHECKING"));
    }
}
