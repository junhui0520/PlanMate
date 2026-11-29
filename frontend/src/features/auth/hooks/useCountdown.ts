import { useCallback, useEffect, useState } from 'react';

/*
 * 남은 시간 타이머 (ACC-01-02 인증번호 유효 05:00·재발송 60초 대기).
 * 끝 시각(Date.now() 기준)을 들고 있다가 1초마다 남은 초를 다시 계산한다.
 * 그래서 백그라운드 탭에서 타이머가 늦게 불려도 돌아오면 바로 맞는 값이 된다.
 */

export interface UseCountdownResult {
  remainingSeconds: number; // 남은 초 (0이면 끝남)
  isRunning: boolean;
  start: (seconds: number) => void;
  reset: () => void;
}

const TICK_MS = 1000;

function secondsUntil(endAt: number): number {
  return Math.max(0, Math.ceil((endAt - Date.now()) / 1000));
}

/** 사용: const timer = useCountdown(); timer.start(300); formatMmSs(timer.remainingSeconds) */
export function useCountdown(): UseCountdownResult {
  const [endAt, setEndAt] = useState<number | null>(null);
  const [remainingSeconds, setRemainingSeconds] = useState(0);

  useEffect(() => {
    if (endAt === null) return undefined;
    const timer = setInterval(() => {
      const left = secondsUntil(endAt);
      setRemainingSeconds(left);
      if (left === 0) setEndAt(null); // 0이면 멈춘다
    }, TICK_MS);
    return () => clearInterval(timer); // 다시 시작·초기화·언마운트 때 정리
  }, [endAt]);

  const start = useCallback((seconds: number) => {
    const whole = Math.max(0, Math.floor(seconds));
    setRemainingSeconds(whole);
    setEndAt(whole > 0 ? Date.now() + whole * 1000 : null);
  }, []);

  const reset = useCallback(() => {
    setRemainingSeconds(0);
    setEndAt(null);
  }, []);

  return { remainingSeconds, isRunning: endAt !== null && remainingSeconds > 0, start, reset };
}

/** 300 -> "05:00", 65 -> "01:05" (ACC-01-02 "남은 시간 05:00") */
export function formatMmSs(seconds: number): string {
  const whole = Math.max(0, Math.floor(seconds));
  const minutes = Math.floor(whole / 60);
  return `${String(minutes).padStart(2, '0')}:${String(whole % 60).padStart(2, '0')}`;
}
