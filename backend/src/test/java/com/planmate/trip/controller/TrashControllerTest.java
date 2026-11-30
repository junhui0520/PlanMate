package com.planmate.trip.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.trip.dto.TrashListResponse;
import com.planmate.trip.service.TrashService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TRP-05 휴지통 API 확인 (contracts/trip.yaml DELETE /api/trips/{tripId}, GET /api/trips/trash, POST /api/trips/{tripId}/restore,
 * DELETE /api/trips/trash, DELETE /api/trips/trash/{tripId}).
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

    @Test
    @WithMockUser
    void 휴지통_목록을_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        LocalDateTime deletedAt = LocalDateTime.of(2026, 11, 29, 21, 15, 30);
        given(trashService.getTrash(MEMBER_ID)).willReturn(List.of(new TrashListResponse(12L, "부산 2박 3일", "부산",
                LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 7), deletedAt, deletedAt.plusDays(7))));

        mockMvc.perform(get("/api/trips/trash"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tripId").value(12))
                .andExpect(jsonPath("$.data[0].deletedAt").value("2026-11-29T21:15:30"))
                .andExpect(jsonPath("$.data[0].purgeAt").value("2026-12-06T21:15:30"));
    }

    @Test
    @WithMockUser
    void 복원하면_성공_응답만_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(post("/api/trips/12/restore").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        then(trashService).should().restore(12L, MEMBER_ID);
    }

    @Test
    @WithMockUser
    void 보관_기간이_지나면_409와_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        willThrow(new BusinessException(ErrorCode.TRIP_RESTORE_EXPIRED)).given(trashService).restore(12L, MEMBER_ID);

        mockMvc.perform(post("/api/trips/12/restore").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("보관 기간이 지나 복원할 수 없어요."));
    }

    // ===== TRP-05-05 휴지통 비우기·개별 영구 삭제 =====

    @Test
    @WithMockUser
    void 휴지통을_비우면_성공_응답만_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(delete("/api/trips/trash").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        // /trash는 휴지통 이동(/{tripId})으로 가지 않는다
        then(trashService).should().emptyTrash(MEMBER_ID);
        then(trashService).shouldHaveNoMoreInteractions();
    }

    @Test
    @WithMockUser
    void 휴지통_비우기에_실패하면_500과_다시_시도_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        willThrow(new BusinessException(ErrorCode.TRASH_EMPTY_FAILED)).given(trashService).emptyTrash(MEMBER_ID);

        mockMvc.perform(delete("/api/trips/trash").with(csrf()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.data.code").value("TRASH_EMPTY_FAILED"))
                .andExpect(jsonPath("$.message").value("휴지통을 비우지 못했어요. 다시 시도해 주세요."));
    }

    @Test
    @WithMockUser
    void 휴지통_여행_하나를_영구_삭제하면_성공_응답만_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(delete("/api/trips/trash/12").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        then(trashService).should().purgeTrip(12L, MEMBER_ID);
    }

    @Test
    @WithMockUser
    void 개별_영구_삭제에_실패하면_500과_다시_시도_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        willThrow(new BusinessException(ErrorCode.TRIP_PURGE_FAILED)).given(trashService).purgeTrip(12L, MEMBER_ID);

        mockMvc.perform(delete("/api/trips/trash/12").with(csrf()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.data.code").value("TRIP_PURGE_FAILED"))
                .andExpect(jsonPath("$.message").value("삭제하지 못했어요. 다시 시도해 주세요."));
    }
}
