package com.planmate.notification.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.notification.dto.NotificationReadResponse;
import com.planmate.notification.dto.NotificationResponse;
import com.planmate.notification.dto.UnreadCountResponse;
import com.planmate.notification.service.NotificationMessageMaker;
import com.planmate.notification.service.NotificationService;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 알림함 조회·읽음 (SUP-03-01). 약속: contracts/notification.yaml
 * 로그인 회원 본인만, 이용 제한 회원도 쓸 수 있다(커뮤니티 제한 검사 없음).
 */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final NotificationMessageMaker notificationMessageMaker;
    private final AccountStatusChecker accountStatusChecker;

    // SUP-03-01 알림함 목록, 20줄씩 (예: /api/notifications?page=1). 음수 page는 INVALID_INPUT
    @GetMapping
    public ApiResponse<PageResponse<NotificationResponse>> getNotifications(
            @RequestParam(name = "page", defaultValue = "0")
            @Min(value = 0, message = "입력값을 확인해 주세요.") int page) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        Page<NotificationItem> items = notificationService.findItems(memberId, page);
        List<NotificationResponse> content = notificationMessageMaker.toResponses(memberId, items.getContent());
        return ApiResponse.ok(new PageResponse<>(content, items.getNumber(), items.getSize(),
                items.getTotalElements(), items.getTotalPages(), items.hasNext()));
    }

    // SUP-03-01 안 읽은 수 (배지)
    @GetMapping("/unread-count")
    public ApiResponse<UnreadCountResponse> getUnreadCount() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(new UnreadCountResponse(notificationService.countUnread(memberId)));
    }

    // SUP-03-01 알림 누름: 읽음 → 이동할 곳 판정 (차례로 부름)
    @PostMapping("/{notificationId}/read")
    public ApiResponse<NotificationReadResponse> read(@PathVariable("notificationId") Long notificationId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ReadTarget target = notificationService.read(memberId, notificationId);
        return ApiResponse.ok(notificationMessageMaker.resolve(memberId, target));
    }

    // SUP-03-01 모두 읽음 → 읽은 뒤 안 읽은 수
    @PostMapping("/read-all")
    public ApiResponse<UnreadCountResponse> readAll() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(new UnreadCountResponse(notificationService.readAll(memberId)));
    }
}
