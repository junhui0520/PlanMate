import { useId, useState } from 'react';
import type { ChangeEvent, ComponentPropsWithRef } from 'react';

type NativeInputProps = Omit<ComponentPropsWithRef<'input'>, 'type' | 'value' | 'defaultValue' | 'onChange'>;

export interface PasswordInputProps extends NativeInputProps {
  value: string;
  onValueChange: (value: string) => void;
  label?: string;
  hint?: string;
  error?: string;
  requiredMark?: boolean; // 칸 이름 옆 빨간 * (ACC-01-01 가입 필수 칸)
}

/**
 * 비밀번호 가림 입력 + 눈 아이콘으로 표시 전환 (ACC-02-01, ACC-01-01).
 * 공통 Input 모양(pm-field)을 그대로 쓰고, 눈 버튼만 입력칸 오른쪽 안에 둔다(pm-auth__password).
 * 값은 자르거나 trim하지 않는다(A-P01).
 */
export function PasswordInput({
  value,
  onValueChange,
  label,
  hint,
  error,
  requiredMark = false,
  id,
  className,
  disabled,
  ...rest
}: PasswordInputProps) {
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
          {requiredMark && (
            <span className="pm-field__required" aria-hidden="true">
              *
            </span>
          )}
        </label>
      )}
      <div className="pm-auth__password">
        <input
          aria-required={requiredMark || undefined}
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
          {/* Figma '아이콘/눈' path 그대로. 가려짐 = 그냥 눈, 보임 = 빗금을 더한 눈 (Figma에 빗금 눈은 없어 선 하나만 더함) */}
          <svg
            width="16"
            height="16"
            viewBox="0 0 16 16"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M1.33333 8C1.33333 8 3.33333 3.33333 8 3.33333C12.6667 3.33333 14.6667 8 14.6667 8C14.6667 8 12.6667 12.6667 8 12.6667C3.33333 12.6667 1.33333 8 1.33333 8Z" />
            <path d="M10 8C10 9.10457 9.10457 10 8 10C6.89543 10 6 9.10457 6 8C6 6.89543 6.89543 6 8 6C9.10457 6 10 6.89543 10 8Z" />
            {visible && <line x1="2" y1="14" x2="14" y2="2" />}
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
