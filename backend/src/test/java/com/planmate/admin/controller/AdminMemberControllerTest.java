package com.planmate.admin.controller;

import com.planmate.admin.dto.AdminMemberResponse;
import com.planmate.admin.dto.RestrictionRequest;
import com.planmate.admin.dto.RestrictionRevokeRequest;
import com.planmate.admin.entity.MemberRestriction;
import com.planmate.admin.service.AdminMemberService;
import com.planmate.admin.service.AdminMemberService.RestrictionFilter;
import com.planmate.admin.service.MemberRestrictionService;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    @MockitoBean
    private MemberRestrictionService memberRestrictionService;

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

    // ===== ADM-01-02·03 이용 제한 설정·해제

    @Test
    @WithMockUser(roles = "ADMIN")
    void 제한_설정은_입력을_그대로_넘기고_성공() throws Exception {
        mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"ETC\",\"adminNote\":\"  광고 링크를 반복해서 올림  \",\"days\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(memberRestrictionService).restrict(7L,
                new RestrictionRequest(MemberRestriction.Reason.ETC, "  광고 링크를 반복해서 올림  ", 30));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 사유가_없거나_메모가_10자_미만이면_정의서_문구() throws Exception {
        for (String body : List.of(
                "{\"adminNote\":\"광고 링크를 반복해서 올림\",\"days\":7}",
                "{\"reasonCode\":\"SPAM\",\"adminNote\":\"   짧은 메모      \",\"days\":7}",
                "{\"reasonCode\":\"SPAM\",\"days\":7}")) {
            mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.data.fieldErrors[0].field").value("reasonAndNoteEntered"))
                    .andExpect(jsonPath("$.data.fieldErrors[0].message").value("제한 사유와 관리자 메모를 입력해 주세요."));
        }
        verify(memberRestrictionService, never()).restrict(any(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 메모_10자는_통과_1000자_초과나_허용되지_않은_기간은_입력값_확인() throws Exception {
        mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"SPAM\",\"adminNote\":\" " + "가".repeat(10) + " \",\"days\":1}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"SPAM\",\"adminNote\":\"" + "가".repeat(1000) + "\",\"days\":3}"))
                .andExpect(status().isOk());
        for (String body : List.of(
                "{\"reasonCode\":\"SPAM\",\"adminNote\":\"" + "가".repeat(1001) + "\",\"days\":7}",
                "{\"reasonCode\":\"SPAM\",\"adminNote\":\"광고 링크를 반복해서 올림\",\"days\":2}",
                "{\"reasonCode\":\"SPAM\",\"adminNote\":\"광고 링크를 반복해서 올림\"}")) {
            mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.fieldErrors[0].message").value("입력값을 확인해 주세요."));
        }
        mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"OTHER\",\"adminNote\":\"광고 링크를 반복해서 올림\",\"days\":7}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(memberRestrictionService, org.mockito.Mockito.times(2)).restrict(any(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 해제_사유는_앞뒤_공백을_빼고_5자에서_500자() throws Exception {
        mockMvc.perform(post("/api/admin/members/7/restrictions/31/revoke").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"revokeReason\":\" 오처리확인 \"}"))
                .andExpect(status().isOk());
        verify(memberRestrictionService).revoke(7L, 31L, new RestrictionRevokeRequest(" 오처리확인 "));
        mockMvc.perform(post("/api/admin/members/7/restrictions/31/revoke").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"revokeReason\":\"" + "가".repeat(500) + "\"}"))
                .andExpect(status().isOk());

        for (String reason : List.of("  오처리  ", "가".repeat(501), "")) {
            mockMvc.perform(post("/api/admin/members/7/restrictions/31/revoke").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"revokeReason\":\"" + reason + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.fieldErrors[0].field").value("revokeReasonValid"))
                    .andExpect(jsonPath("$.data.fieldErrors[0].message").value("입력값을 확인해 주세요."));
        }
        verify(memberRestrictionService, org.mockito.Mockito.times(2)).revoke(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 서비스_거부는_공통_형식으로() throws Exception {
        willThrow(new BusinessException(ErrorCode.ADMIN_REAUTH_REQUIRED)).given(memberRestrictionService).restrict(any(), any());
        willThrow(new BusinessException(ErrorCode.RESTRICTION_ALREADY_PROCESSED))
                .given(memberRestrictionService).revoke(any(), any(), any());

        mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"SPAM\",\"adminNote\":\"광고 링크를 반복해서 올림\",\"days\":7}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("ADMIN_REAUTH_REQUIRED"))
                .andExpect(jsonPath("$.message").value("보안을 위해 본인 확인을 다시 진행해 주세요."));
        mockMvc.perform(post("/api/admin/members/7/restrictions/31/revoke").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"revokeReason\":\"오처리 확인\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("다른 관리자가 먼저 처리했어요. 최신 상태를 확인해 주세요."));
    }

    @Test
    @WithMockUser
    void 일반_회원은_제한_해제를_부를_수_없다() throws Exception {
        mockMvc.perform(post("/api/admin/members/7/restrictions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"SPAM\",\"adminNote\":\"광고 링크를 반복해서 올림\",\"days\":7}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("ADMIN_ONLY"));
        mockMvc.perform(post("/api/admin/members/7/restrictions/31/revoke").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"revokeReason\":\"오처리 확인\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(memberRestrictionService);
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
