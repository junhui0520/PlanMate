import { useId } from 'react';
import type { ChangeEvent, ReactNode } from 'react';
import { formatMmSs } from '../hooks/useCountdown';

const CODE_LENGTH = 6; // A-F03 인증번호 6자리 숫자

export interface VerificationCodeInputProps {
  value: string;
  onValueChange: (value: string) => void;
  remainingSeconds?: number; // 있으면 칸 아래 왼쪽에 "남은 시간 mm:ss"
  disabled?: boolean;
  error?: string;
  action?: ReactNode; // 칸 오른쪽 버튼 ([인증 확인])
  requiredMark?: boolean; // 칸 이름 옆 빨간 * (ACC-01-01 가입 필수 칸). 기본 false
}

/** 숫자가 아닌 글자는 지우고 앞 6자리만 남긴다. 문자열이라 앞자리 0이 그대로다 (A-F03) */
function sanitizeCode(raw: string): string {
  return raw.replace(/[^0-9]/g, '').slice(0, CODE_LENGTH);
}

/**
 * A-02 인증번호 입력 한 줄 (ACC-01-03): [숫자 6자리] [인증 확인] + 칸 아래 "남은 시간 05:00".
 * 붙여넣기 "12a-34 56"은 "123456"으로 바꾼다.
 */
export function VerificationCodeInput({
  value,
  onValueChange,
  remainingSeconds,
  disabled = false,
  error,
  action,
  requiredMark = false,
}: VerificationCodeInputProps) {
  const inputId = useId();
  const errorId = `${inputId}-error`;
  const timerId = `${inputId}-timer`;
  const showTimer = remainingSeconds !== undefined;
  const describedBy = [error ? errorId : null, showTimer ? timerId : null].filter(Boolean).join(' ') || undefined;

  return (
    <div className="pm-field">
      <label className="pm-field__label" htmlFor={inputId}>
        인증번호
        {requiredMark && (
          <span className="pm-field__required" aria-hidden="true">
            *
          </span>
        )}
      </label>
      <div className="pm-auth__row">
        <input
          id={inputId}
          type="text"
          inputMode="numeric"
          autoComplete="one-time-code"
          className="pm-field__input"
          placeholder="숫자 6자리"
          value={value}
          onChange={(event: ChangeEvent<HTMLInputElement>) => onValueChange(sanitizeCode(event.target.value))}
          disabled={disabled}
          aria-required={requiredMark || undefined}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
        />
        {action}
      </div>
      {showTimer && (
        <p id={timerId} className="pm-field__hint">
          남은 시간 {formatMmSs(remainingSeconds)}
        </p>
      )}
      {error && (
        <p id={errorId} className="pm-field__error">
          {error}
        </p>
      )}
    </div>
  );
}
