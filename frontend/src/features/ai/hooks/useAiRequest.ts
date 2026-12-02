/*
 * 추천 요청 상태 (AIT-02 요청, AIT-07-01 생성 중·실패). 결과는 화면이 들고 있고 서버에 저장하지 않는다.
 * - 요청 -> 생성 중 -> 추천안(미리보기) 또는 실패(원인별 안내 + [다시 시도])
 * - 생성 중에 창을 닫으면(이 훅을 쓰는 화면이 사라지면) 요청을 버린다(결과를 저장하지 않음)
 * - 추천안을 받을 때마다 적용용 요청 식별값을 하나 만든다(같은 추천안은 [다시 시도]해도 한 번만 적용)
 * TODO(4단계, AIT-07-01): 1분 간격·남은 초 표시, 현재 단계 강조, 실패 원인 구분
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { newRequestKey } from '../../schedule/api/scheduleApi';
import { AI_TEXT, requestAiPlan } from '../api/aiApi';
import type { AiCondition, AiPlanResponse } from '../api/aiApi';

export type AiRequestState =
  | { status: 'idle' }
  | { status: 'loading' }
  | { status: 'failed'; message: string }
  | { status: 'done'; plan: AiPlanResponse; requestKey: string };

export function useAiRequest(tripId: number) {
  const [state, setState] = useState<AiRequestState>({ status: 'idle' });
  const controllerRef = useRef<AbortController | null>(null);

  // 화면이 사라지면 진행 중인 요청을 버린다
  useEffect(() => () => controllerRef.current?.abort(), []);

  const request = useCallback(
    (condition: AiCondition) => {
      controllerRef.current?.abort();
      const controller = new AbortController();
      controllerRef.current = controller;
      setState({ status: 'loading' });
      requestAiPlan(tripId, condition, controller.signal)
        .then((plan) => {
          if (!controller.signal.aborted) setState({ status: 'done', plan, requestKey: newRequestKey() });
        })
        .catch((error: unknown) => {
          if (controller.signal.aborted) return;
          if (error instanceof ApiError && error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
          setState({ status: 'failed', message: failureMessage(error) });
        });
    },
    [tripId],
  );

  /** 진행 중인 요청을 버리고 처음 상태로 (생성 중 [닫기]) */
  const cancel = useCallback(() => {
    controllerRef.current?.abort();
    setState({ status: 'idle' });
  }, []);

  return { state, request, cancel };
}

/**
 * 실패 안내: 서버가 준 문구(후보 없음·편집 권한·추천 준비 실패 등). 조건 칸 오류면 그 칸 문구.
 * 원인을 모르면(네트워크·서버 내부 오류) "추천을 만들지 못했어요. 기존 일정은 그대로예요." (AIT-07-01)
 */
function failureMessage(error: unknown): string {
  if (!(error instanceof ApiError) || error.status === 0 || error.code === null || error.code === 'INTERNAL_SERVER_ERROR') {
    return AI_TEXT.failed;
  }
  if (error.code === 'INVALID_INPUT' && error.fieldErrors.length > 0) return error.fieldErrors[0].message;
  return error.message || AI_TEXT.failed;
}
