import { useId, useRef, useState } from 'react';
import type { ChangeEvent, FocusEvent, ReactNode } from 'react';

// ACC-01-01 도메인 드롭박스 목록 (Figma A-02)
const DOMAIN_OPTIONS = ['naver.com', 'daum.net', 'gmail.com', 'nate.com', 'kakao.com'];
const SELECT_NONE = ''; // "선택하세요" (처음)
const SELECT_DIRECT = 'direct'; // "직접 입력"

export interface EmailInputProps {
  label?: string; // 칸 이름 (기본 "이메일", 비밀번호 찾기 A-04는 "가입 이메일")
  onValueChange: (value: string) => void; // '아이디@도메인' 한 값 (둘 다 비면 '')
  onBlur?: () => void; // 아이디·도메인·드롭박스 묶음에서 포커스가 빠져나갈 때
  disabled?: boolean; // 인증 완료 뒤 잠금
  error?: string;
  action?: ReactNode; // 줄 오른쪽 버튼 ([인증번호 받기]·[다시 받기]·[이메일 변경])
  requiredMark?: boolean; // 칸 이름 옆 빨간 * (ACC-01-01 가입 필수 칸)
}

/**
 * A-02·A-04 이메일 입력 한 줄 (ACC-01-01·ACC-04-02): [아이디] @ [도메인] [드롭박스] [버튼].
 * 목록의 도메인을 고르면 도메인 칸을 그 값으로 채우고 읽기 전용으로 둔다.
 * "선택하세요"·"직접 입력"이면 도메인 칸에 직접 입력한다(지금 값은 그대로 두고, "직접 입력"은 칸으로 포커스).
 * 아이디 칸에 '@'가 들어오면(붙여넣기·자동완성 포함) '@' 앞은 아이디 칸, 뒤는 도메인 칸으로 나눈다.
 * 값은 앞뒤 공백·대소문자를 바꾸지 않고 그대로 넘긴다(정규화는 검사와 서버가 한다, A-P03).
 */
export function EmailInput({
  label = '이메일',
  onValueChange,
  onBlur,
  disabled = false,
  error,
  action,
  requiredMark = false,
}: EmailInputProps) {
  const inputId = useId();
  const errorId = `${inputId}-error`;
  const domainRef = useRef<HTMLInputElement>(null);
  const [localPart, setLocalPart] = useState('');
  const [domain, setDomain] = useState('');
  const [selected, setSelected] = useState(SELECT_NONE);
  const domainLocked = selected !== SELECT_NONE && selected !== SELECT_DIRECT;

  const emit = (nextLocal: string, nextDomain: string) => {
    onValueChange(nextLocal === '' && nextDomain === '' ? '' : `${nextLocal}@${nextDomain}`);
  };

  const handleLocalChange = (event: ChangeEvent<HTMLInputElement>) => {
    const raw = event.target.value;
    const at = raw.indexOf('@');
    if (at < 0) {
      setLocalPart(raw);
      emit(raw, domain);
      return;
    }
    // '@' 앞은 아이디 칸, 뒤는 도메인 칸 (ACC-01-01 [아이디] @ [도메인])
    const nextLocal = raw.slice(0, at);
    const afterAt = raw.slice(at + 1);
    setLocalPart(nextLocal);
    if (afterAt === '') {
      // '@'까지만 쳤으면 도메인은 그대로 두고 도메인 칸으로 넘어가 이어서 치게 한다
      if (selected === SELECT_NONE) setSelected(SELECT_DIRECT);
      emit(nextLocal, domain);
      domainRef.current?.focus();
      return;
    }
    // '@' 뒤가 목록에 있으면(대소문자 무시) 그 값을 고르고 도메인 칸 잠금, 없으면 "직접 입력"으로 도메인 칸에
    const listed = DOMAIN_OPTIONS.find((option) => option === afterAt.toLowerCase());
    if (listed) {
      setSelected(listed);
      setDomain(listed);
      emit(nextLocal, listed);
      return;
    }
    setSelected(SELECT_DIRECT);
    setDomain(afterAt);
    emit(nextLocal, afterAt);
    domainRef.current?.focus();
  };

  const handleDomainChange = (event: ChangeEvent<HTMLInputElement>) => {
    setDomain(event.target.value);
    emit(localPart, event.target.value);
  };

  const handleSelectChange = (event: ChangeEvent<HTMLSelectElement>) => {
    const next = event.target.value;
    setSelected(next);
    if (next === SELECT_DIRECT) {
      domainRef.current?.focus();
      return;
    }
    if (next !== SELECT_NONE) {
      setDomain(next);
      emit(localPart, next);
    }
  };

  // 묶음 안에서 칸을 옮길 때는 검사하지 않는다 (아이디만 쓰고 도메인으로 넘어갈 때 오류가 먼저 뜨지 않게)
  const handleGroupBlur = (event: FocusEvent<HTMLDivElement>) => {
    const next = event.relatedTarget;
    if (next instanceof Node && event.currentTarget.contains(next)) return;
    onBlur?.();
  };

  return (
    <div className="pm-field">
      <label className="pm-field__label" htmlFor={inputId}>
        {label}
        {requiredMark && (
          <span className="pm-field__required" aria-hidden="true">
            *
          </span>
        )}
      </label>
      <div className="pm-auth__row">
        <div className="pm-auth__email" onBlur={handleGroupBlur}>
          <input
            id={inputId}
            type="text"
            inputMode="email"
            className="pm-field__input pm-auth__email-id"
            placeholder="이메일 아이디"
            autoComplete="username"
            value={localPart}
            onChange={handleLocalChange}
            disabled={disabled}
            aria-required={requiredMark || undefined}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? errorId : undefined}
          />
          <span className="pm-auth__at" aria-hidden="true">
            @
          </span>
          <input
            ref={domainRef}
            type="text"
            inputMode="email"
            className="pm-field__input pm-auth__email-domain"
            placeholder="직접 입력"
            aria-label="이메일 도메인"
            value={domain}
            onChange={handleDomainChange}
            readOnly={domainLocked}
            disabled={disabled}
            aria-required={requiredMark || undefined}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? errorId : undefined}
          />
          <select
            className="pm-auth__select"
            aria-label="이메일 도메인 선택"
            value={selected}
            onChange={handleSelectChange}
            disabled={disabled}
          >
            <option value={SELECT_NONE}>선택하세요</option>
            {DOMAIN_OPTIONS.map((option) => (
              <option key={option} value={option}>
                {option}
              </option>
            ))}
            <option value={SELECT_DIRECT}>직접 입력</option>
          </select>
        </div>
        {action}
      </div>
      {error && (
        <p id={errorId} className="pm-field__error">
          {error}
        </p>
      )}
    </div>
  );
}
