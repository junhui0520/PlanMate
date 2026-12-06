/*
 * 알림함 서버 호출 (SUP-03-01, contracts/notification.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 * 실패하면 ApiError가 나가고 message에 서버 안내 문구가 들어 있다(네트워크 실패면 '').
 */
import { api } from '../../../shared/api/client';
import type { PageResponse } from '../../../shared/api/client';

/** 알림 종류 (notification.yaml NotificationResponse.type) */
export type NotificationType =
  | 'SCHEDULE_CHANGED'
  | 'TRIP_DELETED'
  | 'POST_COMMENT'
  | 'INQUIRY_ANSWERED'
  | 'TRIP_JOINED'
  | 'ROLE_CHANGED'
  | 'TRIP_KICKED'
  | 'COMMUNITY_RESTRICTED'
  | 'RESTRICTION_REVOKED'
  | 'REPORT_RESULT'
  | 'POST_ADMIN_HIDDEN'
  | 'POST_ADMIN_UNHIDDEN'
  | 'COMMENT_ADMIN_DELETED';

/** 알림함 한 줄 (SUP-03-01). 일정 변경은 같은 여행·같은 읽음 여부끼리 묶인 한 줄 */
export interface NotificationResponse {
  notificationId: number; // 대표 알림 ID (누르면 이 ID로 읽음)
  type: NotificationType;
  message: string; // 서버가 만든 문구 그대로 보여 준다
  read: boolean;
  createdAt: string; // 줄의 시각 (묶음이면 가장 최근 알림 시각)
}

/** 안 읽은 줄 수 (SUP-03-01 배지) */
export interface UnreadCountResponse {
  unreadCount: number;
}

/** 알림을 눌렀을 때 이동할 곳·안내 (SUP-03-01) */
export interface NotificationReadResponse {
  // TRIP = /trips/{moveId}, POST = /community/{moveId}, INQUIRY = /cs/inquiries/{moveId}, COMMUNITY = /community (moveId null)
  moveTo: 'TRIP' | 'POST' | 'INQUIRY' | 'COMMUNITY' | null;
  moveId: number | null;
  notice: string | null; // 이동하지 못할 때 보여 줄 안내
}

/** SUP-03-01 알림함 목록 (20줄씩, page는 0부터): GET /api/notifications */
export function getNotifications(page: number): Promise<PageResponse<NotificationResponse>> {
  return api.get<PageResponse<NotificationResponse>>('/api/notifications', { page });
}

/** SUP-03-01 안 읽은 수 (배지): GET /api/notifications/unread-count */
export function getUnreadCount(): Promise<UnreadCountResponse> {
  return api.get<UnreadCountResponse>('/api/notifications/unread-count');
}

/** SUP-03-01 알림 누름 = 읽음 + 이동할 곳: POST /api/notifications/{notificationId}/read */
export function readNotification(notificationId: number): Promise<NotificationReadResponse> {
  return api.post<NotificationReadResponse>(`/api/notifications/${notificationId}/read`);
}

/** SUP-03-01 모두 읽음 → 읽은 뒤 안 읽은 수: POST /api/notifications/read-all */
export function readAllNotifications(): Promise<UnreadCountResponse> {
  return api.post<UnreadCountResponse>('/api/notifications/read-all');
}
