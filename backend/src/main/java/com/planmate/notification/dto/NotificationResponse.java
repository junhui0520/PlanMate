package com.planmate.notification.dto;

import java.time.LocalDateTime;

/**
 * 알림함 한 줄 (SUP-03-01). 일정 변경은 같은 여행·같은 읽음 여부끼리 한 줄로 묶여 있다.
 *
 * @param notificationId 대표 알림 ID (누르면 POST /api/notifications/{notificationId}/read)
 * @param type           알림 종류 (SCHEDULE_CHANGED / TRIP_DELETED / POST_COMMENT)
 * @param message        보여 줄 문구 (본문 사본이 아니라 보여 줄 때 만든 것, SUP-03-03)
 * @param read           읽음 여부 (안 읽음이면 화면이 점 표시)
 * @param createdAt      줄의 시각 (묶음이면 가장 최근 알림 시각)
 */
public record NotificationResponse(Long notificationId, String type, String message, boolean read,
                                   LocalDateTime createdAt) {
}
