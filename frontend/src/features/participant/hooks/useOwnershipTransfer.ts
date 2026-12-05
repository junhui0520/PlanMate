/*
 * 지금 대기 중인 소유권 이전 요청 읽기 (COL-05). 참여자 관리 창(A-13·A-14)과 여행 화면 카드가 같이 쓴다.
 * 요청자·대상자가 아니면 서버가 null을 준다. 못 읽으면(네트워크 등) 카드를 보여 주지 않는다(로그인 만료는 useAuth가 처리).
 */
import { useCallback, useEffect, useState } from 'react';
import { fetchOwnershipTransfer } from '../api/participantApi';
import type { OwnershipTransfer } from '../api/participantApi';

export interface UseOwnershipTransferResult {
  transfer: OwnershipTransfer | null;
  reload: () => void;
  clear: () => void; // 수락·거절·취소가 끝나면 카드를 바로 없앤다
}

export function useOwnershipTransfer(tripId: number): UseOwnershipTransferResult {
  // 어느 여행에서 읽은 값인지 같이 둔다(여행이 바뀌면 옛 값을 쓰지 않음)
  const [state, setState] = useState<{ tripId: number; transfer: OwnershipTransfer | null } | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;
    fetchOwnershipTransfer(tripId).then(
      (transfer) => {
        if (active) setState({ tripId, transfer });
      },
      () => {
        if (active) setState({ tripId, transfer: null });
      },
    );
    return () => {
      active = false;
    };
  }, [tripId, reloadKey]);

  const reload = useCallback(() => setReloadKey((key) => key + 1), []);
  const clear = useCallback(() => setState({ tripId, transfer: null }), [tripId]);

  return { transfer: state?.tripId === tripId ? state.transfer : null, reload, clear };
}
