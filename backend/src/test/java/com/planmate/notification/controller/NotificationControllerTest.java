package com.planmate.notification.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.notification.dto.NotificationReadResponse;
import com.planmate.notification.dto.NotificationResponse;
import com.planmate.notification.entity.Notification.TargetType;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.service.NotificationMessageMaker;
import com.planmate.notification.service.NotificationService;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SUP-03-01 알림함 API 확인 (contracts/notification.yaml GET /api/notifications, GET /api/notifications/unread-count,
 * POST /api/notifications/{notificationId}/read, POST /api/notifications/read-all).
 */
@WebMvcTest(NotificationController.class)
class NotificationControllerTest {

    private static final Long MEMBER_ID = 7L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NotificationService notificationService;

    @MockitoBean
    private NotificationMessageMaker notificationMessageMaker;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @Test
    @WithMockUser
    void 알림함_목록을_페이지_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 15, 30);
        List<NotificationItem> items = List.of(
                new NotificationItem(31L, Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, 12L, false, t, 3));
        given(notificationService.findItems(MEMBER_ID, 1)).willReturn(new PageImpl<>(items, PageRequest.of(1, 20), 21));
        given(notificationMessageMaker.toResponses(MEMBER_ID, items)).willReturn(List.of(
                new NotificationResponse(31L, "SCHEDULE_CHANGED", "참여하던 여행의 일정이 바뀌었어요.", false, t)));

        mockMvc.perform(get("/api/notifications").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].notificationId").value(31))
                .andExpect(jsonPath("$.data.content[0].type").value("SCHEDULE_CHANGED"))
                .andExpect(jsonPath("$.data.content[0].message").value("참여하던 여행의 일정이 바뀌었어요."))
                .andExpect(jsonPath("$.data.content[0].read").value(false))
                .andExpect(jsonPath("$.data.content[0].createdAt").value("2026-12-02T09:15:30"))
                .andExpect(jsonPath("$.data.content[0].count").doesNotExist())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.totalElements").value(21))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @WithMockUser
    void page가_없으면_0페이지() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(notificationService.findItems(MEMBER_ID, 0)).willReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));
        given(notificationMessageMaker.toResponses(MEMBER_ID, List.of())).willReturn(List.of());

        mockMvc.perform(get("/api/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.page").value(0));
    }

    @Test
    @WithMockUser
    void 음수_page는_400_입력값_오류() throws Exception {
        mockMvc.perform(get("/api/notifications").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.data.fieldErrors[0].field").value("page"))
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("입력값을 확인해 주세요."));
        then(notificationService).should(never()).findItems(any(), anyInt());
    }

    @Test
    @WithMockUser
    void 안_읽은_수를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(notificationService.countUnread(MEMBER_ID)).willReturn(4L);

        mockMvc.perform(get("/api/notifications/unread-count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(4));
    }

    @Test
    @WithMockUser
    void 알림을_누르면_읽은_뒤_이동할_곳을_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        ReadTarget target = new ReadTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, 12L);
        given(notificationService.read(MEMBER_ID, 31L)).willReturn(target);
        given(notificationMessageMaker.resolve(MEMBER_ID, target)).willReturn(NotificationReadResponse.moveToTrip(12L));

        mockMvc.perform(post("/api/notifications/31/read").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.moveTo").value("TRIP"))
                .andExpect(jsonPath("$.data.moveId").value(12))
                .andExpect(jsonPath("$.data.notice").isEmpty());
    }

    @Test
    @WithMockUser
    void 없거나_남의_알림이면_404() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(notificationService.read(MEMBER_ID, 999L)).willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        mockMvc.perform(post("/api/notifications/999/read").with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("RESOURCE_NOT_ACCESSIBLE"))
                .andExpect(jsonPath("$.message").value("이미 삭제되었거나 볼 수 없는 내용이에요."));
        then(notificationMessageMaker).shouldHaveNoInteractions();
    }

    @Test
    @WithMockUser
    void 모두_읽음은_남은_안_읽은_수를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(notificationService.readAll(MEMBER_ID)).willReturn(0L);

        mockMvc.perform(post("/api/notifications/read-all").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(0));
    }
}
