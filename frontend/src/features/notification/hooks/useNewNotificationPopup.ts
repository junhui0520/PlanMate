import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { useToast } from '../../../shared/hooks/useToast';
import { getNotifications, readNotification } from '../api/notificationApi';
import type { NotificationReadResponse, NotificationResponse, NotificationType } from '../api/notificationApi';

// 새 알림 말풍선이 떠 있는 시간
const POPUP_DURATION_MS = 3000;
// 서버 문구가 없을 때(네트워크 실패) 공통 문구 (contracts/common.yaml INTERNAL_SERVER_ERROR와 같은 글자)
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

/**
 * SUP-03-01 알림을 눌렀을 때 갈 화면 주소. 갈 곳이 없으면 null (그때는 서버 안내 notice를 보여 준다).
 * 알림함(NotificationPanel)과 새 알림 말풍선이 같이 쓴다.
 */
export function notificationPath(res: NotificationReadResponse, type: NotificationType): string | null {
  if (res.moveTo === 'TRIP' && res.moveId !== null) return `/trips/${res.moveId}`;
  if (res.moveTo === 'POST' && res.moveId !== null) return `/community/${res.moveId}`;
  // ADM-06-02 문의 답변 → 내 문의 상세
  if (res.moveTo === 'INQUIRY' && res.moveId !== null) return `/cs/inquiries/${res.moveId}`;
  // ADM-01-02·03 이용 제한·해제 → 커뮤니티 목록 (제한 중이면 맨 위 안내 띠에 사유·기간)
  if (res.moveTo === 'COMMUNITY') return '/community';
  // ADM-02-03 관리자 비공개 → 마이페이지 내 게시글(PUB-02-04). 서버는 이동할 곳을 주지 않아 화면에서 정함 (12/07 D 요청)
  if (type === 'POST_ADMIN_HIDDEN') return '/mypage/posts';
  return null;
}

export interface NewNotificationPopup {
  /** 지금 떠 있는 새 알림 (없으면 null) */
  item: NotificationResponse | null;
  /** 실시간 안 읽은 수가 줄지 않았을 때 부른다 (useUnreadCount의 onNewPush) */
  check: () => void;
  /** [보기]: 읽음 → 배지 다시 조회 → 알림함과 같은 곳으로 이동 */
  view: () => void;
  /** 말풍선 닫기 */
  close: () => void;
}

/**
 * SUP-03-01 새 알림 말풍선 (12/08 A 동의, D 구현). 종 아이콘 바로 아래에 3초 떴다 사라진다(NotificationPopup).
 * - 서버가 실시간으로 보내는 값은 안 읽은 수뿐이라 문구는 목록 0페이지 맨 위 줄에서 읽는다.
 * - 맨 위 줄이 안 읽음이고 직전에 본 맨 위 줄(알림 ID + 시각)과 다를 때만 띄운다.
 *   참여·역할 변경 알림은 같은 줄을 지금 시각으로 덮어쓰므로 ID가 같아도 시각이 바뀌면 새 알림으로 본다.
 * - 알림함이 열려 있으면(suppressed) 띄우지 않는다.
 * - 조회 실패는 안내하지 않는다(배지는 이미 바뀌었으므로 보조 표시).
 * @param onRead 읽음 처리 뒤 배지를 다시 조회
 * @param suppressed 알림함이 열려 있으면 true
 */
export function useNewNotificationPopup(onRead: () => void, suppressed: boolean): NewNotificationPopup {
  const toast = useToast();
  const navigate = useNavigate();
  const [item, setItem] = useState<NotificationResponse | null>(null);
  const seqRef = useRef(0); // 새 알림이 잇달아 오면 마지막 조회 결과만 띄운다
  const lastTopRef = useRef<string | null>(null); // 직전에 본 맨 위 줄 (알림 ID + 시각)
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const mountedRef = useRef(false);
  const onReadRef = useRef(onRead);
  const suppressedRef = useRef(suppressed);

  useEffect(() => {
    onReadRef.current = onRead;
  }, [onRead]);

  const clearTimer = useCallback(() => {
    if (timerRef.current !== null) {
      clearTimeout(timerRef.current);
      timerRef.current = null;
    }
  }, []);

  const close = useCallback(() => {
    clearTimer();
    setItem(null);
  }, [clearTimer]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      seqRef.current += 1;
      clearTimer();
    };
  }, [clearTimer]);

  // 알림함이 열려 있는 동안 새로 띄우지 않는다 (열 때 떠 있던 것은 NotificationBell이 close로 닫음)
  useEffect(() => {
    suppressedRef.current = suppressed;
  }, [suppressed]);

  const check = useCallback(() => {
    seqRef.current += 1;
    const seq = seqRef.current;
    getNotifications(0)
      .then((res) => {
        const top = res.content[0];
        if (seq !== seqRef.current || !mountedRef.current || !top) return;
        const key = `${top.notificationId}@${top.createdAt}`;
        const seen = key === lastTopRef.current;
        lastTopRef.current = key; // 알림함이 열려 있어 안 띄운 것도 본 것으로 둔다
        if (top.read || seen || suppressedRef.current) return;
        clearTimer();
        setItem(top);
        timerRef.current = setTimeout(() => {
          timerRef.current = null;
          setItem(null);
        }, POPUP_DURATION_MS);
      })
      .catch(() => {
        // 보조 표시라 실패해도 안내하지 않는다
      });
  }, [clearTimer]);

  const view = useCallback(() => {
    if (!item) return;
    const target = item;
    close();
    readNotification(target.notificationId)
      .then((read) => {
        onReadRef.current();
        const path = notificationPath(read, target.type);
        if (path) navigate(path);
        else if (read.notice) toast.show({ message: read.notice, type: 'error' });
      })
      .catch((error: unknown) => {
        // 401은 client.ts가 로그인 화면으로 보낸다
        if (error instanceof ApiError && error.status === 401) return;
        const message = error instanceof ApiError && error.message ? error.message : MSG_REQUEST_FAILED;
        toast.show({ message, type: 'error' });
      });
  }, [item, close, navigate, toast]);

  return { item, check, view, close };
}
