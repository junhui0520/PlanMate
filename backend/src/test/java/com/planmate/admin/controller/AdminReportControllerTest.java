package com.planmate.admin.controller;

import com.planmate.admin.dto.ReportListResponse;
import com.planmate.admin.dto.ReportProcessRequest;
import com.planmate.admin.dto.ReportUnhideRequest;
import com.planmate.admin.entity.ReportAction;
import com.planmate.admin.service.ReportReviewService;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.exception.GlobalExceptionHandler;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import com.planmate.community.entity.Report;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ADM-02-01~04 /api/admin/reports, /api/admin/posts/{postId}/unhide (contracts/admin.yaml). 실제 SecurityConfig로 확인 */
@WebMvcTest(AdminReportController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, GlobalExceptionHandler.class})
class AdminReportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReportReviewService reportReviewService;

    @Test
    @WithMockUser(roles = "ADMIN")
    void 목록은_조건을_그대로_넘기고_조건이_없으면_전체_첫_페이지() throws Exception {
        given(reportReviewService.search(Report.Status.DONE, Report.TargetType.POST, Report.Reason.SPAM, 2))
                .willReturn(new PageResponse<>(List.of(new ReportListResponse(31L, Report.TargetType.POST, false,
                        Report.Reason.SPAM, Report.Status.DONE, LocalDateTime.of(2026, 12, 5, 10, 0))), 2, 20, 41, 3, false));

        mockMvc.perform(get("/api/admin/reports").param("status", "DONE").param("targetType", "POST")
                        .param("reason", "SPAM").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].reportId").value(31))
                .andExpect(jsonPath("$.data.content[0].targetDeleted").value(false))
                .andExpect(jsonPath("$.data.content[0].reporterId").doesNotExist());
        mockMvc.perform(get("/api/admin/reports")).andExpect(status().isOk());
        verify(reportReviewService).search(null, null, null, 0);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 모르는_조건이나_음수_페이지면_400() throws Exception {
        for (String[] param : new String[][] {{"status", "OPEN"}, {"targetType", "USER"}, {"reason", "OTHER"}, {"page", "-1"}}) {
            mockMvc.perform(get("/api/admin/reports").param(param[0], param[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        }
        verify(reportReviewService, never()).search(any(), any(), any(), anyInt());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 처리는_입력을_그대로_넘긴다() throws Exception {
        mockMvc.perform(post("/api/admin/reports/31/process").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"HIDE\",\"reason\":\" 광고 확인 \",\"expectedUpdatedAt\":\"2026-12-04T09:30:15.123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(reportReviewService).process(31L, new ReportProcessRequest(ReportAction.Decision.HIDE, " 광고 확인 ",
                LocalDateTime.of(2026, 12, 4, 9, 30, 15, 123456000)));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 처리_결과가_없거나_UNHIDE이거나_사유가_5자에서_500자가_아니면_400() throws Exception {
        for (String body : List.of(
                "{\"reason\":\"광고 확인\"}",
                "{\"decision\":\"UNHIDE\",\"reason\":\"광고 확인\"}",
                "{\"decision\":\"DISMISS\",\"reason\":\"  위반  \"}",
                "{\"decision\":\"DISMISS\",\"reason\":\"" + "가".repeat(501) + "\"}",
                "{\"decision\":\"BLOCK\",\"reason\":\"광고 확인\"}")) {
            mockMvc.perform(post("/api/admin/reports/31/process").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        }
        mockMvc.perform(post("/api/admin/reports/31/process").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"GONE\",\"reason\":\"" + "가".repeat(500) + "\"}"))
                .andExpect(status().isOk());
        verify(reportReviewService, times(1)).process(any(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 처리_거부는_공통_형식으로() throws Exception {
        willThrow(new BusinessException(ErrorCode.REPORT_TARGET_CHANGED)).given(reportReviewService).process(any(), any());
        willThrow(new BusinessException(ErrorCode.REPORT_PROCESS_FAILED)).given(reportReviewService).unhide(any(), any());

        mockMvc.perform(post("/api/admin/reports/31/process").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"DISMISS\",\"reason\":\"위반 아님\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("대상 내용이 바뀌었어요. 다시 확인한 뒤 처리해 주세요."));
        mockMvc.perform(post("/api/admin/posts/9/unhide").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"오처리 확인\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.data.code").value("REPORT_PROCESS_FAILED"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 해제는_사유를_넘기고_5자_미만이면_400() throws Exception {
        mockMvc.perform(post("/api/admin/posts/9/unhide").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"오처리 확인\"}"))
                .andExpect(status().isOk());
        verify(reportReviewService).unhide(9L, new ReportUnhideRequest("오처리 확인"));
        mockMvc.perform(post("/api/admin/posts/9/unhide").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\" 오처리 \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("reasonValid"));
    }

    @Test
    @WithMockUser
    void 일반_회원은_403_ADMIN_ONLY() throws Exception {
        mockMvc.perform(get("/api/admin/reports"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("ADMIN_ONLY"));
        mockMvc.perform(post("/api/admin/reports/31/process").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"DISMISS\",\"reason\":\"위반 아님\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/posts/9/unhide").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"오처리 확인\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reportReviewService);
    }

    @Test
    void 로그인_안_하면_401() throws Exception {
        mockMvc.perform(get("/api/admin/reports/31")).andExpect(status().isUnauthorized());
        verifyNoInteractions(reportReviewService);
    }
}
