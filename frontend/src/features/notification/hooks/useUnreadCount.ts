import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation } from 'react-router';
import { useSyncStatus, useUnreadCountPush } from '../../collab/hooks/useTripSync';
import { getUnreadCount } from '../api/notificationApi';

export interface UseUnreadCountResult {
  count: number;
  /** 서버가 알려 준 값으로 바로 맞춘다 (예: 모두 읽음 응답의 unreadCount) */
  apply: (count: number) => void;
  /** 서버에 다시 묻는다 (예: 알림 하나를 읽은 뒤) */
  refresh: () => void;
}

/**
 * 안 읽은 알림 수 (SUP-03-01 배지). enabled = 로그인 회원일 때만.
 * - 처음 표시될 때와 화면 주소가 바뀔 때 다시 조회
 * - B 실시간 연결(useUnreadCountPush)로 새 알림·읽음 때마다 바로 갱신 (이 훅이 로그인한 동안 연결을 잡는다)
 * - 실시간 값이 직전 값보다 줄지 않았으면 onNewPush (새 알림 말풍선, 12/08). 새 알림이 기존 줄을 '안 읽음·지금 시각'으로
 *   덮어쓰면(참여·역할 변경·일정 변경 묶음) 수가 그대로일 수 있어서 같은 수도 넣는다. 줄면 읽음이라 부르지 않는다
 * - 끊겼다가 다시 연결되면 다시 조회 (끊긴 사이의 개수는 B가 보내 주지 않음)
 * 조회 실패는 배지를 그대로 둔다(보조 표시라 안내하지 않음).
 */
export function useUnreadCount(enabled: boolean, onNewPush?: () => void): UseUnreadCountResult {
  const [count, setCount] = useState(0);
  const countRef = useRef(0); // 실시간 값과 비교할 직전 값
  const onNewPushRef = useRef(onNewPush);
  useEffect(() => {
    onNewPushRef.current = onNewPush;
  }, [onNewPush]);
  // 늦게 도착한 옛 조회 결과가 더 새 값(실시간·응답 값)을 덮지 않게 순번을 둔다
  const seqRef = useRef(0);
  const { pathname } = useLocation();

  const apply = useCallback((next: number) => {
    seqRef.current += 1;
    countRef.current = next;
    setCount(next);
  }, []);

  const refresh = useCallback(() => {
    seqRef.current += 1;
    const seq = seqRef.current;
    getUnreadCount()
      .then((res) => {
        if (seq === seqRef.current) {
          countRef.current = res.unreadCount;
          setCount(res.unreadCount);
        }
      })
      .catch(() => {
        // 배지는 보조 표시라 실패해도 이전 값 그대로 둔다
      });
  }, []);

  // 처음 표시될 때·화면 주소가 바뀔 때
  useEffect(() => {
    if (enabled) refresh();
  }, [enabled, pathname, refresh]);

  // 실시간 갱신 (UNREAD_COUNT). 줄지 않았으면 새 알림일 수 있음 (진짜 새 알림인지는 onNewPush 쪽에서 맨 위 줄로 판단)
  const onPush = useCallback(
    (next: number) => {
      const maybeNew = next >= countRef.current;
      apply(next);
      if (maybeNew) onNewPushRef.current?.();
    },
    [apply],
  );
  useUnreadCountPush(onPush, enabled);

  // 끊김·재연결 뒤 다시 연결되면 다시 조회
  const status = useSyncStatus();
  const prevStatusRef = useRef(status);
  useEffect(() => {
    const prev = prevStatusRef.current;
    prevStatusRef.current = status;
    if (enabled && status === 'connected' && (prev === 'reconnecting' || prev === 'unstable')) refresh();
  }, [enabled, status, refresh]);

  return { count, apply, refresh };
}
