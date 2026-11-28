import { useId, useState } from 'react';
import type { ChangeEvent, ComponentPropsWithRef } from 'react';

type NativeInputProps = Omit<ComponentPropsWithRef<'input'>, 'type' | 'value' | 'defaultValue' | 'onChange'>;

export interface PasswordInputProps extends NativeInputProps {
  value: string;
  onValueChange: (value: string) => void;
  label?: string;
  hint?: string;
  error?: string;
}

/**
 * 비밀번호 가림 입력 + 눈 아이콘으로 표시 전환 (ACC-02-01, ACC-01-01).
 * 공통 Input 모양(pm-field)을 그대로 쓰고, 눈 버튼만 입력칸 오른쪽 안에 둔다(pm-auth__password).
 * 값은 자르거나 trim하지 않는다(A-P01).
 */
export function PasswordInput({ value, onValueChange, label, hint, error, id, className, disabled, ...rest }: PasswordInputProps) {
  const autoId = useId();
  const inputId = id ?? autoId;
  const hintId = `${inputId}-hint`;
  const errorId = `${inputId}-error`;
  const describedBy = [error ? errorId : null, hint ? hintId : null].filter(Boolean).join(' ') || undefined;
  const [visible, setVisible] = useState(false);

  return (
    <div className="pm-field">
      {label && (
        <label className="pm-field__label" htmlFor={inputId}>
          {label}
        </label>
      )}
      <div className="pm-auth__password">
        <input
          {...rest}
          id={inputId}
          type={visible ? 'text' : 'password'}
          className={['pm-field__input', className].filter(Boolean).join(' ')}
          value={value}
          onChange={(event: ChangeEvent<HTMLInputElement>) => onValueChange(event.target.value)}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
        />
        <button
          type="button"
          className="pm-auth__eye"
          aria-label={visible ? '비밀번호 숨기기' : '비밀번호 보기'}
          aria-pressed={visible}
          onClick={() => setVisible((current) => !current)}
          disabled={disabled}
        >
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true">
            <path d="M1 12s4-7 11-7 11 7 11 7-4 7-11 7S1 12 1 12z" />
            <circle cx="12" cy="12" r="3" />
            {visible && <line x1="3" y1="21" x2="21" y2="3" />}
          </svg>
        </button>
      </div>
      {error && (
        <p id={errorId} className="pm-field__error">
          {error}
        </p>
      )}
      {hint && (
        <p id={hintId} className="pm-field__hint">
          {hint}
        </p>
      )}
    </div>
  );
}
