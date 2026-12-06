/*
 * 운영 조치 실행 + 본인 재확인 (ACC-07-03). 회원 상세(이용 제한·해제)와 신고 상세(처리·관리자 비공개 해제)가 같이 쓴다.
 * - 조치가 ADMIN_REAUTH_REQUIRED면 재확인 창을 띄우고, 재확인 성공 뒤 원래 조치를 **1번만** 다시 보낸다.
 * - 다시 실패하면(또 ADMIN_REAUTH_REQUIRED 포함) 그 오류를 그대로 던져 부른 쪽이 서버 문구를 보여 준다(창을 또 띄우지 않음).
 * - 재확인 창에서 취소하면 runAction은 false.
 * 확장자가 .ts라 창은 그리지 않는다: 부르는 화면이 reauthOpen일 때 <ReauthModal onSuccess={confirmReauth} onCancel={cancelReauth} />.
 */
import { useCallback, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { ADMIN_REAUTH_REQUIRED } from '../api/adminApi';

export interface ReauthAction {
  /** 조치 실행. 성공 true, 재확인 취소 false, 그 밖 실패는 오류를 던진다 */
  runAction: (action: () => Promise<unknown>) => Promise<boolean>;
  /** 재확인 창을 그릴지 */
  reauthOpen: boolean;
  /** 재확인 창 성공 → 원래 조치를 1번 다시 */
  confirmReauth: () => void;
  /** 재확인 창 취소 → runAction은 false */
  cancelReauth: () => void;
}

export function useReauthAction(): ReauthAction {
  const [reauthOpen, setReauthOpen] = useState(false);
  // 재확인 창이 끝나기를 기다리는 조치 (true = 재확인 성공, false = 취소)
  const waiterRef = useRef<((confirmed: boolean) => void) | null>(null);

  const runAction = useCallback(async (action: () => Promise<unknown>): Promise<boolean> => {
    try {
      await action();
      return true;
    } catch (error) {
      if (!(error instanceof ApiError && error.code === ADMIN_REAUTH_REQUIRED)) throw error;
    }
    const confirmed = await new Promise<boolean>((resolve) => {
      waiterRef.current = resolve;
      setReauthOpen(true);
    });
    if (!confirmed) return false;
    await action();
    return true;
  }, []);

  const finish = useCallback((confirmed: boolean) => {
    setReauthOpen(false);
    waiterRef.current?.(confirmed);
    waiterRef.current = null;
  }, []);

  const confirmReauth = useCallback(() => finish(true), [finish]);
  const cancelReauth = useCallback(() => finish(false), [finish]);

  return { runAction, reauthOpen, confirmReauth, cancelReauth };
}
