import { useLayoutEffect, useRef } from 'react';
import type { RefObject } from 'react';
import { createPortal } from 'react-dom';
import './NotificationPopup.css';

// SUP-03-01 새 알림 말풍선의 버튼 이름
const LABEL_VIEW = '보기';
// 화면 오른쪽 끝과 말풍선 사이 최소 간격(px, --space-2와 같은 값)
const SCREEN_GAP = 8;
// 말풍선 바깥 왼쪽 끝에서 꼬리 끝까지 기본 거리(px) = CSS 꼬리 left 기본값(--space-3, 12) + 테두리 1.5 + 꼬리 네모 절반 6
const TAIL_TIP_FROM_LEFT = 19.5;
// 꼬리 네모 절반 + 테두리 (꼬리 끝 위치 → CSS left 값으로 바꿀 때 뺌)
const TAIL_HALF_WITH_BORDER = 7.5;
// 꼬리가 둥근 모서리에 걸리지 않게 말풍선 양 끝에서 떨어뜨릴 최소 거리(px, --space-3와 같은 값)
const TAIL_EDGE_GAP = 12;

export interface NotificationPopupProps {
  /** 말풍선을 붙일 종 버튼 */
  anchorRef: RefObject<HTMLElement | null>;
  /** 서버가 만든 알림 문구 그대로 */
  message: string;
  /** [보기] */
  onView: () => void;
}

/**
 * SUP-03-01 새 알림 말풍선 (12/08). 종 아이콘 바로 아래에서 오른쪽(내 정보·로그아웃 아래)으로 뻗고, 왼쪽 위 꼬리가 종을 가리키는 채팅 말풍선 모양.
 * 위쪽 고정 메뉴(GNB)보다 위에 보이도록 body에 붙이고, 위치는 종 버튼 위치를 재서 정한다.
 * 3초 뒤 사라지는 시간은 useNewNotificationPopup이 맡는다.
 */
export function NotificationPopup({ anchorRef, message, onView }: NotificationPopupProps) {
  const popupRef = useRef<HTMLDivElement>(null);

  // 그리기 전에 종 버튼 바로 아래로 옮긴다 (state를 쓰지 않고 style만 바꿈)
  // 꼬리 끝 = 종 가운데가 되도록 말풍선 왼쪽 끝을 종 가운데보다 TAIL_TIP_FROM_LEFT만큼 왼쪽에 두고 오른쪽으로 뻗는다.
  // 화면 오른쪽 끝에서 잘리면 SCREEN_GAP 안쪽까지 왼쪽으로 당기고, 당긴 만큼 꼬리를 오른쪽으로 옮겨 계속 종을 가리키게 한다.
  useLayoutEffect(() => {
    const anchor = anchorRef.current;
    const popup = popupRef.current;
    if (!anchor || !popup) return;
    const rect = anchor.getBoundingClientRect();
    const screenWidth = document.documentElement.clientWidth;
    const width = popup.offsetWidth;
    const bellCenter = rect.left + rect.width / 2;
    const wanted = bellCenter - TAIL_TIP_FROM_LEFT;
    const left = Math.max(SCREEN_GAP, Math.min(wanted, screenWidth - SCREEN_GAP - width));
    const maxTailLeft = Math.max(TAIL_EDGE_GAP, width - TAIL_EDGE_GAP - 2 * TAIL_HALF_WITH_BORDER);
    const tailLeft = Math.min(Math.max(bellCenter - left - TAIL_HALF_WITH_BORDER, TAIL_EDGE_GAP), maxTailLeft);
    popup.style.top = `${rect.bottom}px`;
    popup.style.left = `${left}px`;
    popup.style.setProperty('--pm-popup-tail-left', `${tailLeft}px`);
  }, [anchorRef, message]);

  return createPortal(
    <div ref={popupRef} className="pm-notification-popup" role="status" aria-live="polite">
      <span className="pm-notification-popup__message">{message}</span>
      <button type="button" className="pm-notification-popup__view" onClick={onView}>
        {LABEL_VIEW}
      </button>
    </div>,
    document.body,
  );
}
