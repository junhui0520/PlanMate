package com.planmate.admin.controller;

import com.planmate.admin.dto.AdminMemberResponse;
import com.planmate.admin.service.AdminMemberService;
import com.planmate.admin.service.AdminMemberService.RestrictionFilter;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.exception.GlobalExceptionHandler;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import com.planmate.member.entity.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ADM-01-01·04 /api/admin/members (contracts/admin.yaml). 실제 SecurityConfig로 관리자만 통과하는지까지 확인한다 */
@WebMvcTest(AdminMemberController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, GlobalExceptionHandler.class})
class AdminMemberControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AdminMemberService adminMemberService;

    @Test
    @WithMockUser(roles = "ADMIN")
    void 관리자는_목록을_받고_조건이_그대로_넘어간다() throws Exception {
        given(adminMemberService.search("지은", Member.Provider.KAKAO, RestrictionFilter.RESTRICTED, 1))
                .willReturn(new PageResponse<>(List.of(new AdminMemberResponse(10023L, "지은", Member.Provider.KAKAO,
                        LocalDateTime.of(2026, 3, 2, 10, 0), true)), 1, 20, 21, 2, false));

        mockMvc.perform(get("/api/admin/members")
                        .param("keyword", "지은").param("provider", "KAKAO").param("restriction", "RESTRICTED").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].memberId").value(10023))
                .andExpect(jsonPath("$.data.content[0].provider").value("KAKAO"))
                .andExpect(jsonPath("$.data.content[0].restricted").value(true))
                .andExpect(jsonPath("$.data.content[0].email").doesNotExist())
                .andExpect(jsonPath("$.data.totalPages").value(2));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 조건을_안_주면_전체_첫_페이지() throws Exception {
        given(adminMemberService.search(null, null, RestrictionFilter.ALL, 0))
                .willReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, false));

        mockMvc.perform(get("/api/admin/members")).andExpect(status().isOk());
        verify(adminMemberService).search(null, null, RestrictionFilter.ALL, 0);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 모르는_가입_유형이나_음수_페이지면_400() throws Exception {
        mockMvc.perform(get("/api/admin/members").param("provider", "APPLE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        mockMvc.perform(get("/api/admin/members").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(adminMemberService, never()).search(any(), any(), any(), anyInt());
    }

    @Test
    @WithMockUser
    void 일반_회원은_403_ADMIN_ONLY() throws Exception {
        mockMvc.perform(get("/api/admin/members"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("ADMIN_ONLY"))
                .andExpect(jsonPath("$.message").value("관리자만 사용할 수 있어요."));
        mockMvc.perform(get("/api/admin/members/10023")).andExpect(status().isForbidden());
        verify(adminMemberService, never()).findDetail(any());
    }

    @Test
    void 로그인_안_하면_401() throws Exception {
        mockMvc.perform(get("/api/admin/members")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/members/10023/trips/1/schedule")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 탈퇴_처리_중이거나_없는_회원은_404() throws Exception {
        given(adminMemberService.findDetail(99L)).willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        mockMvc.perform(get("/api/admin/members/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("RESOURCE_NOT_ACCESSIBLE"));
    }
}
