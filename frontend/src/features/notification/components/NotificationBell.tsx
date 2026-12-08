import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation } from 'react-router';
import { useNewNotificationPopup } from '../hooks/useNewNotificationPopup';
import { useUnreadCount } from '../hooks/useUnreadCount';
import { NotificationPanel } from './NotificationPanel';
import { NotificationPopup } from './NotificationPopup';
import './NotificationPanel.css';

// SUP-03-01 배지: 100 이상은 "99+"
const BADGE_MAX = 99;

function badgeText(count: number): string {
  return count > BADGE_MAX ? `${BADGE_MAX}+` : String(count);
}

// Figma '아이콘/종'(공통 요소 16px 아이콘, GNB에서는 20px)의 path 그대로. 선 색은 글자색을 따른다
function BellIcon() {
  return (
    <svg width="20" height="20" viewBox="0 0 16 16" fill="none" aria-hidden="true" focusable="false">
      <path
        d="M4 5.33333C4 4.27247 4.42143 3.25505 5.17157 2.50491C5.92172 1.75476 6.93913 1.33333 8 1.33333C9.06087 1.33333 10.0783 1.75476 10.8284 2.50491C11.5786 3.25505 12 4.27247 12 5.33333C12 10 14 11.3333 14 11.3333H2C2 11.3333 4 10 4 5.33333Z"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <path
        d="M6.86667 14C6.97826 14.203 7.1423 14.3722 7.34166 14.4901C7.54102 14.608 7.76839 14.6702 8 14.6702C8.23161 14.6702 8.45898 14.608 8.65834 14.4901C8.8577 14.3722 9.02174 14.203 9.13333 14"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/**
 * GNB 종·안 읽은 수 배지 (SUP-03-01, Figma GNB/회원). 회원 GNB에만 둔다(MainLayout).
 * 배지는 0이면 숨기고, 1~99는 숫자, 100 이상은 "99+". 누르면 알림함을 열고 다시 누르면 닫는다.
 * 화면을 연 동안 새 알림이 오면 종 바로 아래 말풍선에 문구와 [보기]를 3초 띄운다(NotificationPopup, 12/08). 알림함이 열려 있으면 띄우지 않는다.
 */
export function NotificationBell() {
  const [open, setOpen] = useState(false);
  // 새 알림이 오면 종 아래 말풍선(문구 + [보기]). [보기]로 읽으면 배지를 다시 조회 (refreshRef: 아래 useUnreadCount의 refresh)
  const refreshRef = useRef<() => void>(() => {});
  const onRead = useCallback(() => refreshRef.current(), []);
  const popup = useNewNotificationPopup(onRead, open);
  const { count, apply, refresh } = useUnreadCount(true, popup.check);
  useEffect(() => {
    refreshRef.current = refresh;
  }, [refresh]);
  const [panelTop, setPanelTop] = useState(0);
  const buttonRef = useRef<HTMLButtonElement>(null);

  // 화면 주소가 바뀌면(GNB 링크 등) 알림함을 닫는다. 알림을 눌러 이동할 때 닫는 것과 같은 규칙 (SUP-03-01)
  const { pathname } = useLocation();
  const [prevPathname, setPrevPathname] = useState(pathname);
  if (pathname !== prevPathname) {
    setPrevPathname(pathname);
    if (open) setOpen(false);
  }

  const toggle = () => {
    if (!open) {
      // 알림함은 GNB 바로 아래부터. GNB가 고정이 아니라서 열 때 GNB 아래 끝 위치를 잰다
      const header = buttonRef.current?.closest('header');
      setPanelTop(Math.max(0, header?.getBoundingClientRect().bottom ?? 0));
      popup.close(); // 알림함을 열면 새 알림 말풍선은 닫는다
    }
    setOpen((prev) => !prev);
  };

  const close = useCallback(() => setOpen(false), []);

  return (
    <>
      <button
        ref={buttonRef}
        type="button"
        className="pm-notification-bell"
        aria-label="알림"
        aria-haspopup="dialog"
        aria-expanded={open}
        onClick={toggle}
      >
        <BellIcon />
        {count > 0 && <span className="pm-notification-bell__badge">{badgeText(count)}</span>}
      </button>
      {!open && popup.item && (
        <NotificationPopup anchorRef={buttonRef} message={popup.item.message} onView={popup.view} />
      )}
      {open && <NotificationPanel top={panelTop} onClose={close} onUnreadCount={apply} onRefreshCount={refresh} />}
    </>
  );
}
