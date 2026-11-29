/*
 * 실시간 연결·다른 사람 변경 받기 (COL-06-01). 약속: contracts/collab.yaml
 * - 연결은 브라우저 탭마다 1개(/api/ws)만 연다. 쓰는 화면이 하나도 없으면 닫는다.
 *   (A 알림 배지도 이 연결을 쓰기로 해서, A가 붙으면 로그인한 동안 계속 열어 둔다)
 * - 여행 화면은 useTripSync로 그 여행에 들어가고(JOIN_TRIP) 나간다(LEAVE_TRIP).
 * - 다른 파트 화면은 useTripChanges로 필요한 변경만 받는다(직접 연결을 열지 않음).
 * - 끊기면 1·2·4·8·16초, 이후 30초마다 다시 연결 (기준값 '재연결 간격').
 *   다시 붙으면 보고 있던 여행에 다시 들어가고, 화면은 onRejoined에서 전체 최신 상태를 다시 조회한다.
 * 화면 안내(끊김·다시 연결됨·불안정)는 components/SyncStatus.tsx가 한다.
 */
import { useEffect, useRef, useSyncExternalStore } from 'react';
import { connectSocket } from '../../../shared/api/websocket';
import type { SocketConnection } from '../../../shared/api/websocket';

// ===== 메시지 모양 (contracts/collab.yaml) =====

/** 바뀐 항목 종류 */
export type ChangeType = 'VISIT' | 'MEMO' | 'CANDIDATE' | 'TRIP_INFO' | 'TRIP_PERIOD' | 'CHECKLIST_ITEM' | 'BUDGET_ITEM';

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
  savedBy: number; // 저장한 회원 ID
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
const statusListeners = new Set<() => void>();
const messageListeners = new Set<(message: ServerMessage) => void>();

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
        retryCount = 0;
        setStatus('connected');
        if (joinedTripId !== null) send({ type: 'JOIN_TRIP', tripId: joinedTripId });
      },
      onMessage: (message) => {
        if (connection !== created) return;
        messageListeners.forEach((listener) => listener(message));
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
    let joinedOnce = false;
    const listener = (message: ServerMessage) => {
      if (message.type === 'TRIP_JOINED' && message.tripId === tripId) {
        if (joinedOnce) handlersRef.current.onRejoined?.(); // 처음 들어갈 때는 화면이 이미 조회했음
        joinedOnce = true;
      } else if (message.type === 'TRIP_CHANGED' && message.tripId === tripId) {
        handlersRef.current.onChanged?.(message);
      } else if (message.type === 'TRIP_ACCESS_ENDED' && message.tripId === tripId) {
        handlersRef.current.onAccessEnded?.();
      }
    };
    messageListeners.add(listener);
    acquire();
    joinedTripId = tripId;
    send({ type: 'JOIN_TRIP', tripId });
    return () => {
      messageListeners.delete(listener);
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
