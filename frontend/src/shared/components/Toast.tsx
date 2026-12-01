import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { ToastContext } from '../hooks/useToast';
import type { ToastApi, ToastOptions } from '../hooks/useToast';

// 기준값 '안내 메시지'(12/1 변경): 성공은 3초 뒤 자동으로 사라짐
const SUCCESS_DURATION_MS = 3000;
// 실패는 [다시 시도] 같은 동작 버튼(action)이 없으면 4초 뒤 자동으로 사라짐. 동작 버튼이 있으면 닫을 때까지 남음
const ERROR_DURATION_MS = 4000;

interface ToastState extends ToastOptions {
  id: number; // 교체될 때마다 새로 그리기 위한 값
}

export interface ToastProviderProps {
  children: ReactNode;
}

/**
 * 상태 창 Provider. 화면 아래 가운데 고정, 한 번에 1개(새로 show하면 교체) (기준값 '안내 메시지', Figma 상태 창).
 * - success: 3초 뒤 자동으로 사라짐, role="status"
 * - error: action(예: [다시 시도])이 없으면 4초 뒤 자동으로 사라짐. action이 있으면 X·[닫기]·close()까지 남음. role="alert"
 *   (closeLabel은 버튼 모양만 바꾸고 판정에는 쓰지 않는다)
 * 실시간 연결 끊김·불안정 안내는 B의 SyncStatus가 따로 보여 주므로 이 규칙과 무관하다.
 * 새로 show하면 앞 타이머를 지우고 교체한다.
 * 사용은 hooks/useToast.ts의 useToast().
 */
export function ToastProvider({ children }: ToastProviderProps) {
  const [toast, setToast] = useState<ToastState | null>(null);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const idRef = useRef(0);

  const clearTimer = useCallback(() => {
    if (timerRef.current !== null) {
      clearTimeout(timerRef.current);
      timerRef.current = null;
    }
  }, []);

  const close = useCallback(() => {
    clearTimer();
    setToast(null);
  }, [clearTimer]);

  const show = useCallback(
    (options: ToastOptions) => {
      clearTimer();
      idRef.current += 1;
      const type = options.type ?? 'success';
      setToast({ ...options, type, id: idRef.current });
      // 성공은 3초, 동작 버튼 없는 실패는 4초 뒤 자동으로 닫힘. 동작 버튼 있는 실패는 타이머 없음
      const duration = type === 'success' ? SUCCESS_DURATION_MS : options.action ? null : ERROR_DURATION_MS;
      if (duration !== null) {
        timerRef.current = setTimeout(() => {
          timerRef.current = null;
          setToast(null);
        }, duration);
      }
    },
    [clearTimer],
  );

  // 언마운트 때 타이머 정리
  useEffect(() => clearTimer, [clearTimer]);

  const api = useMemo<ToastApi>(() => ({ show, close }), [show, close]);

  const handleAction = () => {
    toast?.action?.onClick();
    close();
  };

  return (
    <ToastContext value={api}>
      {children}
      {toast && (
        <div
          key={toast.id}
          className="pm-toast"
          role={toast.type === 'error' ? 'alert' : 'status'}
          aria-live={toast.type === 'error' ? undefined : 'polite'}
        >
          <span className="pm-toast__message">{toast.message}</span>
          {toast.action && (
            <button type="button" className="pm-toast__action" onClick={handleAction}>
              {toast.action.label}
            </button>
          )}
          {toast.closeLabel ? (
            <button type="button" className="pm-toast__close" onClick={close}>
              {toast.closeLabel}
            </button>
          ) : (
            <button type="button" className="pm-toast__close" onClick={close} aria-label="닫기">
              <span aria-hidden="true">×</span>
            </button>
          )}
        </div>
      )}
    </ToastContext>
  );
}
