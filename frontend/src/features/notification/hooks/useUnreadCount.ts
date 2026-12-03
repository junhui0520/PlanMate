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
 * - 끊겼다가 다시 연결되면 다시 조회 (끊긴 사이의 개수는 B가 보내 주지 않음)
 * 조회 실패는 배지를 그대로 둔다(보조 표시라 안내하지 않음).
 */
export function useUnreadCount(enabled: boolean): UseUnreadCountResult {
  const [count, setCount] = useState(0);
  // 늦게 도착한 옛 조회 결과가 더 새 값(실시간·응답 값)을 덮지 않게 순번을 둔다
  const seqRef = useRef(0);
  const { pathname } = useLocation();

  const apply = useCallback((next: number) => {
    seqRef.current += 1;
    setCount(next);
  }, []);

  const refresh = useCallback(() => {
    seqRef.current += 1;
    const seq = seqRef.current;
    getUnreadCount()
      .then((res) => {
        if (seq === seqRef.current) setCount(res.unreadCount);
      })
      .catch(() => {
        // 배지는 보조 표시라 실패해도 이전 값 그대로 둔다
      });
  }, []);

  // 처음 표시될 때·화면 주소가 바뀔 때
  useEffect(() => {
    if (enabled) refresh();
  }, [enabled, pathname, refresh]);

  // 실시간 갱신 (UNREAD_COUNT)
  useUnreadCountPush(apply, enabled);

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
