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
          {/* Figma 디자인 시스템 '4색/아이콘/눈 가림'·'4색/아이콘/눈' path 그대로 (24 그림을 16으로 표시).
              가려진 상태 = 눈 가림, 보이는 상태 = 눈 (Figma A-01, 12/4 결정). 선 색은 글자색(CSS) */}
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.8"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            {visible ? (
              <>
                <path d="M2 12C2 12 5.5 5 12 5C18.5 5 22 12 22 12C22 12 18.5 19 12 19C5.5 19 2 12 2 12Z" />
                <path d="M15 12C15 13.6569 13.6569 15 12 15C10.3431 15 9 13.6569 9 12C9 10.3431 10.3431 9 12 9C13.6569 9 15 10.3431 15 12Z" />
              </>
            ) : (
              <>
                <path d="M9.9 9.9C9.55615 10.1579 9.27172 10.4867 9.06599 10.864C8.86026 11.2414 8.73802 11.6586 8.70755 12.0873C8.67708 12.5161 8.73909 12.9463 8.88939 13.349C9.03968 13.7517 9.27475 14.1174 9.57868 14.4213C9.88261 14.7252 10.2483 14.9603 10.651 15.1106C11.0537 15.2609 11.4839 15.3229 11.9127 15.2925C12.3414 15.262 12.7586 15.1397 13.136 14.934C13.5133 14.7283 13.8421 14.4439 14.1 14.1" />
                <path d="M10.7 5.1C11.1308 5.03951 11.565 5.00611 12 5C18.5 5 22 12 22 12C21.5463 12.9664 20.9754 13.8732 20.3 14.7" />
                <path d="M6.6 6.6C4.61272 7.95777 3.02455 9.82213 2 12C2 12 5.5 19 12 19C13.9186 19.0125 15.7979 18.4557 17.4 17.4" />
                <path d="M3 3L21 21" />
              </>
            )}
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
