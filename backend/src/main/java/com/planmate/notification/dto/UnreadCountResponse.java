package com.planmate.notification.dto;

/**
 * 안 읽은 알림 수 (SUP-03-01 배지). 알림함과 같은 묶음 기준의 줄 수. 100 이상이면 화면이 99+로 보여 준다.
 *
 * @param unreadCount 안 읽은 줄 수
 */
public record UnreadCountResponse(long unreadCount) {
}
