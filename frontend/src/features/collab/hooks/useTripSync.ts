/*
 * 실시간 연결·다른 사람 변경 받기 (COL-06-01). 약속: contracts/collab.yaml
 * - 연결은 브라우저 탭마다 1개(/api/ws)만 연다. 쓰는 화면이 하나도 없으면 닫는다.
 *   (A 알림 배지도 이 연결을 쓰기로 해서, A가 붙으면 로그인한 동안 계속 열어 둔다)
 * - 여행 화면은 useTripSync로 그 여행에 들어가고(JOIN_TRIP) 나간다(LEAVE_TRIP).
 * - 다른 파트 화면은 useTripChanges로 필요한 변경만 받는다(직접 연결을 열지 않음).
 *   끊겼다 다시 붙은 것은 useTripRejoined로 받아 그 화면을 다시 조회한다(11/30 D 요청).
 * - A 알림 배지(GNB 종)는 useUnreadCountPush로 읽지 않은 알림 수(UNREAD_COUNT)를 받는다. 여행에는 들어가지 않는다.
 * - 끊기면 1·2·4·8·16초, 이후 30초마다 다시 연결 (기준값 '재연결 간격').
 *   다시 붙으면 보고 있던 여행에 다시 들어가고, 화면은 onRejoined에서 전체 최신 상태를 다시 조회한다.
 * 화면 안내(끊김·다시 연결됨·불안정)는 components/SyncStatus.tsx가 한다.
 */
import { useEffect, useRef, useSyncExternalStore } from 'react';
import { connectSocket } from '../../../shared/api/websocket';
import type { SocketConnection } from '../../../shared/api/websocket';

// ===== 메시지 모양 (contracts/collab.yaml) =====

/** 바뀐 항목 종류 */
export type ChangeType =
  | 'VISIT'
  | 'MEMO'
  | 'CANDIDATE'
  | 'TRIP_INFO'
  | 'TRIP_PERIOD'
  | 'CHECKLIST_ITEM'
  | 'BUDGET_ITEM'
  | 'ROUTE_SEGMENT'; // C 구간 경로 조회 끝남 (대상 = 그 구간의 출발 방문 ID)

/** 바뀐 항목 ID와 바뀐 뒤 버전 (버전이 없는 항목이면 version 없음) */
export interface ChangedTarget {
  id: number;
  version?: number;
}

/** 다른 참여자가 저장한 변경. 값은 없으니 화면이 그 항목을 다시 조회한다 */
export interface TripChangedMessage {
  type: 'TRIP_CHANGED';
  tripId: number;
  changeType: ChangeType;
  targets: ChangedTarget[];
  savedBy?: number; // 저장한 회원 ID. 시스템 작업(구간 경로 조회 등)이면 없음
  savedAt: string; // "2026-11-29T21:15:30"
}

type ServerMessage =
  | { type: 'TRIP_JOINED'; tripId: number }
  | TripChangedMessage
  | { type: 'TRIP_ACCESS_ENDED'; tripId: number }
  | { type: 'UNREAD_COUNT'; unreadCount: number };

/**
 * 연결 상태
 * - idle: 쓰는 화면이 없어 연결 안 함 / connecting: 처음 연결 중 / connected: 연결됨
 * - reconnecting: 끊겨서 다시 연결하는 중 / unstable: 30초 간격이 된 뒤에도 계속 실패
 */
export type SyncStatus = 'idle' | 'connecting' | 'connected' | 'reconnecting' | 'unstable';

// ===== 탭 하나에 연결 1개 (모듈 저장소) =====

const RETRY_DELAYS_MS = [1_000, 2_000, 4_000, 8_000, 16_000, 30_000]; // 마지막 값(30초)을 계속 쓴다
// '재연결 실패가 계속됨'의 기준은 기능정의서에 없어서 collab.yaml 제안대로: 30초 간격이 된 뒤에도 실패하면
const UNSTABLE_AFTER = RETRY_DELAYS_MS.length;

let connection: SocketConnection | null = null;
let status: SyncStatus = 'idle';
let retryCount = 0;
let retryTimer: ReturnType<typeof setTimeout> | null = null;
let users = 0; // 연결을 쓰는 화면 수
let joinedTripId: number | null = null; // 지금 들어가 있는 여행 (다시 붙으면 다시 들어간다)
let rejoinPending = false; // 끊겼다 다시 연결돼서 JOIN_TRIP을 다시 보냈고, 서버 답(TRIP_JOINED)을 기다리는 중
const statusListeners = new Set<() => void>();
const messageListeners = new Set<(message: ServerMessage) => void>();
const rejoinListeners = new Set<(tripId: number) => void>(); // 다시 붙은 여행 ID를 받는 화면들

function setStatus(next: SyncStatus): void {
  if (next === status) return;
  status = next;
  statusListeners.forEach((listener) => listener());
}

function send(data: unknown): void {
  if (connection?.isOpen()) connection.send(data);
}

function open(): void {
  retryTimer = null;
  try {
    // 예전 연결이 늦게 닫히면서 지금 연결을 지우지 않게, 지금 연결(created)에서 온 소식만 처리한다
    const created: SocketConnection = connectSocket<ServerMessage>('/api/ws', {
      onOpen: () => {
        if (connection !== created) return;
        // 처음 연결(connecting)이 아니라 끊겼다 다시 붙은 것인지
        const reconnected = status === 'reconnecting' || status === 'unstable';
        retryCount = 0;
        setStatus('connected');
        if (joinedTripId !== null) {
          rejoinPending = reconnected;
          send({ type: 'JOIN_TRIP', tripId: joinedTripId });
        }
      },
      onMessage: (message) => {
        if (connection !== created) return;
        messageListeners.forEach((listener) => listener(message));
        // 다시 붙은 뒤 그 여행에 다시 들어갔으면(TRIP_JOINED) "다시 붙음"을 알린다. 들어가지 못했으면(TRIP_ACCESS_ENDED) 알리지 않음
        if (rejoinPending && (message.type === 'TRIP_JOINED' || message.type === 'TRIP_ACCESS_ENDED') && message.tripId === joinedTripId) {
          rejoinPending = false;
          if (message.type === 'TRIP_JOINED') rejoinListeners.forEach((listener) => listener(message.tripId));
        }
      },
      onClose: () => {
        if (connection !== created) return;
        connection = null;
        if (users > 0) scheduleRetry();
      },
    });
    connection = created;
  } catch {
    // 서버 주소 설정이 없는 등 연결 자체를 못 만들면 끊긴 것과 같이 다시 시도
    connection = null;
    scheduleRetry();
  }
}

function scheduleRetry(): void {
  if (retryTimer !== null) return;
  setStatus(retryCount >= UNSTABLE_AFTER ? 'unstable' : 'reconnecting');
  const delay = RETRY_DELAYS_MS[Math.min(retryCount, RETRY_DELAYS_MS.length - 1)];
  retryCount += 1;
  retryTimer = setTimeout(open, delay);
}

function acquire(): void {
  users += 1;
  if (users === 1 && connection === null && retryTimer === null) {
    setStatus('connecting');
    open();
  }
}

function release(): void {
  users = Math.max(0, users - 1);
  if (users > 0) return;
  if (retryTimer !== null) clearTimeout(retryTimer);
  retryTimer = null;
  retryCount = 0;
  joinedTripId = null;
  rejoinPending = false;
  const closing = connection;
  connection = null;
  closing?.close();
  setStatus('idle');
}

// ===== 화면에서 쓰는 훅 =====

export interface TripSyncHandlers {
  onChanged?: (message: TripChangedMessage) => void; // 다른 참여자가 이 여행을 저장함
  onAccessEnded?: () => void; // 이 여행에 더 이상 들어갈 수 없음 (나가기·내보내기·휴지통)
  onRejoined?: () => void; // 끊겼다 다시 붙음 -> 전체 최신 상태를 다시 조회
}

/**
 * 여행 화면용: 그 여행에 들어가서 변경을 받는다. tripId가 null이거나 enabled가 false면 연결하지 않는다.
 * 예) useTripSync(trip.tripId, { onChanged: (m) => ..., onAccessEnded: () => ..., onRejoined: () => ... })
 */
export function useTripSync(tripId: number | null, handlers: TripSyncHandlers, enabled = true): void {
  const handlersRef = useRef(handlers);
  useEffect(() => {
    handlersRef.current = handlers; // 매번 새 함수가 와도 연결을 다시 하지 않게 최신 것만 기억
  });

  useEffect(() => {
    if (!enabled || tripId === null) return;
    const listener = (message: ServerMessage) => {
      if (message.type === 'TRIP_CHANGED' && message.tripId === tripId) {
        handlersRef.current.onChanged?.(message);
      } else if (message.type === 'TRIP_ACCESS_ENDED' && message.tripId === tripId) {
        handlersRef.current.onAccessEnded?.();
      }
    };
    // 끊겼다 다시 붙음 (처음 들어갈 때는 화면이 이미 조회해서 알리지 않음)
    const rejoinListener = (rejoinedTripId: number) => {
      if (rejoinedTripId === tripId) handlersRef.current.onRejoined?.();
    };
    messageListeners.add(listener);
    rejoinListeners.add(rejoinListener);
    acquire();
    joinedTripId = tripId;
    send({ type: 'JOIN_TRIP', tripId });
    return () => {
      messageListeners.delete(listener);
      rejoinListeners.delete(rejoinListener);
      if (joinedTripId === tripId) {
        send({ type: 'LEAVE_TRIP', tripId });
        joinedTripId = null;
      }
      release();
    };
  }, [tripId, enabled]);
}

/**
 * 다른 파트 화면용 구독 (11/29 C와 정함): 이 여행의 변경 중 필요한 종류만 받는다.
 * 여행에 들어가는 건 여행 화면(useTripSync)이 하므로 여기서는 받기만 한다.
 * 예) C AI 미리보기: useTripChanges(tripId, (m) => { if (m.changeType === 'VISIT') setApplyBlocked(true); })
 */
export function useTripChanges(tripId: number | null, onChanged: (message: TripChangedMessage) => void, enabled = true): void {
  const onChangedRef = useRef(onChanged);
  useEffect(() => {
    onChangedRef.current = onChanged;
  });

  useEffect(() => {
    if (!enabled || tripId === null) return;
    const listener = (message: ServerMessage) => {
      if (message.type === 'TRIP_CHANGED' && message.tripId === tripId) onChangedRef.current(message);
    };
    messageListeners.add(listener);
    acquire();
    return () => {
      messageListeners.delete(listener);
      release();
    };
  }, [tripId, enabled]);
}

/**
 * 다른 파트 화면용: 연결이 끊겼다 이 여행에 다시 들어갔을 때 알림 (11/30 D 요청).
 * 끊긴 동안 놓친 변경이 있을 수 있으니 받으면 그 화면 데이터를 다시 조회한다. 처음 들어갈 때는 부르지 않는다.
 * 예) D 경비: useTripRejoined(tripId, () => reloadBudget());
 */
export function useTripRejoined(tripId: number | null, onRejoined: () => void, enabled = true): void {
  const onRejoinedRef = useRef(onRejoined);
  useEffect(() => {
    onRejoinedRef.current = onRejoined;
  });

  useEffect(() => {
    if (!enabled || tripId === null) return;
    const listener = (rejoinedTripId: number) => {
      if (rejoinedTripId === tripId) onRejoinedRef.current();
    };
    rejoinListeners.add(listener);
    acquire();
    return () => {
      rejoinListeners.delete(listener);
      release();
    };
  }, [tripId, enabled]);
}

/**
 * A 알림 배지용 (12/03 A 요청): 읽지 않은 알림 수(UNREAD_COUNT)를 받으면 onCount를 부른다.
 * enabled인 동안 연결을 잡아 둔다(로그인한 동안). 여행에는 들어가지 않는다.
 * 알림 저장이 커밋된 뒤, 그리고 알림함에서 읽었을 때 온다. 끊겼다 다시 붙은 사이의 개수는 오지 않으니 필요하면 화면이 다시 조회한다.
 * 예) GNB 종: useUnreadCountPush((count) => setUnread(count), auth.member !== null);
 */
export function useUnreadCountPush(onCount: (count: number) => void, enabled = true): void {
  const onCountRef = useRef(onCount);
  useEffect(() => {
    onCountRef.current = onCount;
  });

  useEffect(() => {
    if (!enabled) return;
    const listener = (message: ServerMessage) => {
      if (message.type === 'UNREAD_COUNT') onCountRef.current(message.unreadCount);
    };
    messageListeners.add(listener);
    acquire();
    return () => {
      messageListeners.delete(listener);
      release();
    };
  }, [enabled]);
}

/** 지금 연결 상태 (SyncStatus 화면 안내용) */
export function useSyncStatus(): SyncStatus {
  return useSyncExternalStore(
    (listener) => {
      statusListeners.add(listener);
      return () => statusListeners.delete(listener);
    },
    () => status,
  );
}
