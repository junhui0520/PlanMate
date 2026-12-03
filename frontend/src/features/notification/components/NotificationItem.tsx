import { formatRecordedAt } from '../../../shared/utils/date';
import type { NotificationResponse } from '../api/notificationApi';
import './NotificationPanel.css';

export interface NotificationItemProps {
  item: NotificationResponse;
  onSelect: (item: NotificationResponse) => void;
}

/**
 * 알림 한 줄 (SUP-03-01, Figma A-16): 점 · 문구 · 시각.
 * 점은 안 읽음이면 검정 채운 원, 읽음이면 연회색 테두리 빈 원. 문구는 서버 message 그대로.
 * 누르면 읽음 처리 → 이동은 NotificationPanel이 한다.
 */
export function NotificationItem({ item, onSelect }: NotificationItemProps) {
  const dotClass = item.read
    ? 'pm-notification-item__dot'
    : 'pm-notification-item__dot pm-notification-item__dot--unread';
  return (
    <li className="pm-notification-item">
      <button type="button" className="pm-notification-item__button" onClick={() => onSelect(item)}>
        <span className={dotClass} aria-hidden="true" />
        <span className="pm-notification-item__message">{item.message}</span>
        <time className="pm-notification-item__time" dateTime={item.createdAt}>
          {formatRecordedAt(item.createdAt)}
        </time>
      </button>
    </li>
  );
}
