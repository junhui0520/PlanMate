/*
 * 추천 요청 상태 (AIT-02 요청, AIT-07-01 생성 중·실패·1분 간격). 결과는 화면이 들고 있고 서버에 저장하지 않는다.
 * - 요청 -> 생성 중(지금 단계를 1초마다 서버에 묻고 강조) -> 추천안(미리보기) 또는 실패(원인별 안내 + [다시 시도])
 * - 요청마다 추천 요청 식별값을 새로 만든다([다시 시도]도 새 값). 같은 값은 서버가 한 번만 처리한다
 * - 생성 중에 창을 닫으면(이 훅을 쓰는 화면이 사라지면) 요청을 버린다(결과를 저장하지 않음)
 * - 추천안을 받을 때마다 적용용 요청 식별값을 하나 만든다(같은 추천안은 [다시 시도]해도 한 번만 적용)
 *
 * 1분 간격 (같은 회원, 어느 여행이든): 이 화면(브라우저 탭) 안에서 마지막으로 요청한 시각을 들고 있다가
 * [이 조건으로 추천받기]를 막고 남은 초를 보인다(useAiWaitSeconds). 서버도 다시 검사한다.
 * - 요청을 보낼 때 1분 대기를 건다. 실패하면 대기를 원래대로 되돌린다(실패한 요청은 간격에 넣지 않음)
 * - 생성 중에 닫아서 버린 요청은 서버에서는 끝까지 처리될 수 있어 대기를 그대로 둔다
 * - 다른 탭·새로고침 뒤라 화면이 모르는 대기는 서버가 429 AI_REQUEST_TOO_SOON + 남은 초로 알려 주고, 그 초로 대기를 건다
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { newRequestKey } from '../../schedule/api/scheduleApi';
import { AI_REQUEST_INTERVAL_SECONDS, AI_TEXT, getAiProgress, requestAiPlan, tooSoonText } from '../api/aiApi';
import type { AiCondition, AiPlanResponse, AiProgressStep } from '../api/aiApi';

/** 생성 중 단계를 묻는 간격 */
const PROGRESS_POLL_MS = 1000;

export type AiRequestState =
  | { status: 'idle' }
  | { status: 'loading'; step: AiProgressStep }
  | { status: 'failed'; message: string }
  | { status: 'done'; plan: AiPlanResponse; requestKey: string };

export function useAiRequest(tripId: number) {
  const [state, setState] = useState<AiRequestState>({ status: 'idle' });
  const controllerRef = useRef<AbortController | null>(null);

  // 화면이 사라지면 진행 중인 요청과 단계 묻기를 버린다
  useEffect(() => () => controllerRef.current?.abort(), []);

  const request = useCallback(
    (condition: AiCondition) => {
      controllerRef.current?.abort();
      const controller = new AbortController();
      controllerRef.current = controller;
      const requestKey = newRequestKey();
      const previousWait = waitUntil;
      setWaitUntil(Date.now() + AI_REQUEST_INTERVAL_SECONDS * 1000);
      setState({ status: 'loading', step: 'CANDIDATES' });
      const stopPolling = pollProgress(tripId, requestKey, controller.signal, (step) => {
        setState((prev) => (prev.status === 'loading' && prev.step !== step ? { status: 'loading', step } : prev));
      });

      requestAiPlan(tripId, requestKey, condition, controller.signal)
        .then((plan) => {
          if (!controller.signal.aborted) setState({ status: 'done', plan, requestKey: newRequestKey() });
        })
        .catch((error: unknown) => {
          if (controller.signal.aborted) return;
          if (isTooSoon(error)) {
            setWaitUntil(Date.now() + error.retryAfterSeconds * 1000);
          } else {
            setWaitUntil(previousWait); // 실패한 요청은 간격에 넣지 않는다
          }
          if (error instanceof ApiError && error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
          setState({ status: 'failed', message: requestFailureMessage(error) });
        })
        .finally(stopPolling);
    },
    [tripId],
  );

  /** 진행 중인 요청을 버리고 처음 상태로 (생성 중 [닫기], [다시 추천]) */
  const cancel = useCallback(() => {
    controllerRef.current?.abort();
    setState({ status: 'idle' });
  }, []);

  return { state, request, cancel };
}

/** 1분 간격: [이 조건으로 추천받기]를 다시 누를 수 있을 때까지 남은 초 (1초마다 줄어듦, 0이면 누를 수 있음) */
export function useAiWaitSeconds(): number {
  const [seconds, setSeconds] = useState(() => secondsLeft(Date.now()));

  useEffect(() => {
    // 대기가 새로 걸리면 바로, 아니면 1초마다 다시 센다 (그린 뒤 바뀐 값도 1초 안에 맞춰짐)
    const update = () => setSeconds(secondsLeft(Date.now()));
    listeners.add(update);
    const timer = setInterval(update, 1000);
    return () => {
      listeners.delete(update);
      clearInterval(timer);
    };
  }, []);

  return seconds;
}

// ===== 1분 대기 (이 탭 안에서 회원 기준: 여행을 바꿔도 같은 값) =====

let waitUntil = 0; // 다시 요청할 수 있는 시각(ms). 지났으면 대기 없음
const listeners = new Set<() => void>();

function setWaitUntil(at: number): void {
  waitUntil = at;
  listeners.forEach((listener) => listener());
}

function secondsLeft(now: number): number {
  return Math.max(0, Math.ceil((waitUntil - now) / 1000));
}

// ===== 생성 중 단계 묻기 =====

// 1초마다 묻는다. 앞 물음이 끝나기 전에는 다시 묻지 않는다. 묻다가 실패하면 그 번만 건너뛴다(요청 결과에는 영향 없음)
function pollProgress(
  tripId: number,
  requestKey: string,
  signal: AbortSignal,
  onStep: (step: AiProgressStep) => void,
): () => void {
  let asking = false;
  let stopped = false;
  const timer = setInterval(() => {
    if (asking || stopped || signal.aborted) return;
    asking = true;
    getAiProgress(tripId, requestKey, signal)
      .then(({ step }) => {
        if (!stopped && !signal.aborted && step !== null) onStep(step);
      })
      .catch(() => undefined)
      .finally(() => {
        asking = false;
      });
  }, PROGRESS_POLL_MS);
  return () => {
    stopped = true;
    clearInterval(timer);
  };
}

// ===== 실패 안내 (AIT-07-01 원인별) =====

type TooSoonError = ApiError & { retryAfterSeconds: number };

function isTooSoon(error: unknown): error is TooSoonError {
  return error instanceof ApiError && error.code === 'AI_REQUEST_TOO_SOON' && error.retryAfterSeconds !== null;
}

/**
 * - 1분 안에 다시 요청: "1분에 한 번만 추천받을 수 있어요. n초 뒤에 다시 시도해 주세요." (n = 서버가 알려 준 남은 초)
 * - 조건 칸 오류면 그 칸 문구, 그 밖에 서버가 준 문구(후보 없음·편집 권한·추천 준비 실패 등)
 * - 원인을 모르면(네트워크·서버 내부 오류) "추천을 만들지 못했어요. 기존 일정은 그대로예요." (임의 원인을 붙이지 않음)
 */
export function requestFailureMessage(error: unknown): string {
  if (isTooSoon(error)) return tooSoonText(error.retryAfterSeconds);
  if (!(error instanceof ApiError) || error.status === 0 || error.code === null || error.code === 'INTERNAL_SERVER_ERROR') {
    return AI_TEXT.failed;
  }
  if (error.code === 'INVALID_INPUT' && error.fieldErrors.length > 0) return error.fieldErrors[0].message;
  return error.message || AI_TEXT.failed;
}
