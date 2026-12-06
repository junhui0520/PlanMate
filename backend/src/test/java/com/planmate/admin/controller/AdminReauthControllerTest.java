package com.planmate.admin.controller;

import com.planmate.admin.dto.ReauthRequest;
import com.planmate.admin.service.ReauthService;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.exception.GlobalExceptionHandler;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ACC-07-03 POST /api/admin/reauth (contracts/admin.yaml). 실제 SecurityConfig로 관리자만 통과하는지까지 확인한다 */
@WebMvcTest(AdminReauthController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, GlobalExceptionHandler.class})
class AdminReauthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReauthService reauthService;

    @Test
    @WithMockUser(roles = "ADMIN")
    void 비밀번호가_맞으면_성공() throws Exception {
        mockMvc.perform(post("/api/admin/reauth").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"Pm_right1!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(reauthService).reauthenticate(new ReauthRequest("Pm_right1!"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 비밀번호가_틀리면_현재_비밀번호_불일치_문구() throws Exception {
        willThrow(new BusinessException(ErrorCode.CURRENT_PASSWORD_MISMATCH)).given(reauthService).reauthenticate(any());

        mockMvc.perform(post("/api/admin/reauth").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"wrong\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("CURRENT_PASSWORD_MISMATCH"))
                .andExpect(jsonPath("$.message").value("현재 비밀번호가 일치하지 않아요."));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void 비었거나_64자를_넘으면_비교하지_않고_입력값_확인() throws Exception {
        for (String body : new String[] {"{}", "{\"password\":\"\"}", "{\"password\":\"" + "a".repeat(65) + "\"}"}) {
            mockMvc.perform(post("/api/admin/reauth").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        }
        verifyNoInteractions(reauthService);
    }

    @Test
    @WithMockUser
    void 일반_회원은_403_로그인_안_하면_401() throws Exception {
        mockMvc.perform(post("/api/admin/reauth").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"x\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("ADMIN_ONLY"));
        verifyNoInteractions(reauthService);
    }

    @Test
    void 로그인_안_하면_401() throws Exception {
        mockMvc.perform(post("/api/admin/reauth").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(reauthService);
    }
}
