/*
 * 실시간 연결 상태 안내 (COL-06-01). 화면에는 아무것도 그리지 않고 상태 창(토스트)만 띄운다.
 * - 끊김: "연결이 끊겼어요. 다시 연결하는 중..." (다시 연결될 때까지 유지)
 * - 다시 연결됨: "다시 연결됐어요" (3초 뒤 자동으로 사라짐)
 * - 계속 실패: "연결이 불안정해요. 새로고침해 주세요."
 * 여행 화면처럼 실시간 연결을 쓰는 화면에 한 번 넣는다.
 */
import { useEffect, useRef } from 'react';
import { useToast } from '../../../shared/hooks/useToast';
import { useSyncStatus } from '../hooks/useTripSync';
import type { SyncStatus as Status } from '../hooks/useTripSync';

// 안내 문구 (기능정의서 COL-06-01 그대로)
const MSG_DISCONNECTED = '연결이 끊겼어요. 다시 연결하는 중...';
const MSG_RECONNECTED = '다시 연결됐어요';
const MSG_UNSTABLE = '연결이 불안정해요. 새로고침해 주세요.';

export function SyncStatus() {
  const toast = useToast();
  const status = useSyncStatus();
  const previous = useRef<Status>(status);

  useEffect(() => {
    const before = previous.current;
    previous.current = status;
    if (status === before) return;
    if (status === 'reconnecting' && before !== 'reconnecting') {
      toast.show({ message: MSG_DISCONNECTED, type: 'error' }); // 실패·연결 끊김은 닫을 때까지 유지
    } else if (status === 'unstable') {
      toast.show({ message: MSG_UNSTABLE, type: 'error' });
    } else if (status === 'connected' && (before === 'reconnecting' || before === 'unstable')) {
      toast.show({ message: MSG_RECONNECTED }); // 성공은 3초 뒤 자동으로 사라짐
    }
  }, [status, toast]);

  return null;
}
