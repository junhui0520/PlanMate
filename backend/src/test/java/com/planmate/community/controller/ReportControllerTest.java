package com.planmate.community.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.community.dto.ReportRequest;
import com.planmate.community.dto.ReportResponse;
import com.planmate.community.service.ReportService;

/**
 * PUB-09-01 신고 접수 주소 확인 (contracts/community.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(ReportController.class)
class ReportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReportService reportService;

    @Test
    @WithMockUser
    void 게시물_댓글_신고_접수() throws Exception {
        given(reportService.reportPost(eq(100L), any(ReportRequest.class))).willReturn(new ReportResponse(300L));
        given(reportService.reportComment(eq(2L), any(ReportRequest.class))).willReturn(new ReportResponse(301L));

        mockMvc.perform(post("/api/community/posts/100/reports").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"SPAM\",\"detail\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reportId").value(300));
        mockMvc.perform(post("/api/community/comments/2/reports").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"ETC\",\"detail\":\"광고 링크\"}"))
                .andExpect(jsonPath("$.data.reportId").value(301));
    }

    @Test
    @WithMockUser
    void 사유가_없거나_목록에_없으면_400() throws Exception {
        mockMvc.perform(post("/api/community/posts/100/reports").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"detail\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/community/posts/100/reports").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"HATE\"}"))
                .andExpect(status().isBadRequest());
        verify(reportService, never()).reportPost(any(), any());
    }

    @Test
    @WithMockUser
    void 이미_접수된_신고면_409() throws Exception {
        given(reportService.reportPost(eq(100L), any(ReportRequest.class))).willThrow(new BusinessException(ErrorCode.REPORT_DUPLICATE));

        mockMvc.perform(post("/api/community/posts/100/reports").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"SPAM\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 접수된 신고예요."));
    }
}
