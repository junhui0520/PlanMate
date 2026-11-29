package com.planmate.trip.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.service.TrashService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TRP-05-01 여행 삭제 API 확인 (contracts/trip.yaml DELETE /api/trips/{tripId}).
 */
@WebMvcTest(TrashController.class)
class TrashControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TrashService trashService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @Test
    @WithMockUser
    void 삭제하면_성공_응답만_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(delete("/api/trips/12").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        then(trashService).should().moveToTrash(12L, MEMBER_ID);
    }

    @Test
    @WithMockUser
    void 소유자가_아니면_403과_소유자만_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        willThrow(new BusinessException(ErrorCode.TRIP_DELETE_OWNER_ONLY)).given(trashService).moveToTrash(12L, MEMBER_ID);

        mockMvc.perform(delete("/api/trips/12").with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("TRIP_DELETE_OWNER_ONLY"))
                .andExpect(jsonPath("$.message").value("여행 삭제는 소유자만 할 수 있어요."));
    }
}
