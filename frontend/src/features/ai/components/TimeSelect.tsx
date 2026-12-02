/*
 * 시각 고르기 (AIT-01-01): [오전/오후] · 시(01~12) · 분(00·05...55) 선택 목록 세 칸. 값은 24시간 "HH:mm".
 * - required: 빈 칸 없이 항상 값이 있다(하루 활동 시작·종료)
 * - required가 아니면 세 칸마다 "--"(선택 안 함)이 있고, 세 칸을 다 골랐을 때만 값이 생긴다(첫날 도착·마지막 날 출발 시각)
 * 부르는 쪽이 값을 바꾸려면 key를 바꿔 새로 그린다(조건 창은 열 때마다 새로 그려서 그럴 일이 없다).
 */
import { useState } from 'react';
import { HOUR_OPTIONS, MINUTE_OPTIONS, fromTimeParts, toTimeParts } from '../api/aiApi';
import type { Meridiem, TimeParts } from '../api/aiApi';

export interface TimeSelectProps {
  /** 처음 값 "HH:mm". 비어 있으면 null */
  value: string | null;
  onChange: (value: string | null) => void;
  /** 화면 읽기 프로그램용 이름 (예: "활동 시작 시각") */
  label: string;
  required?: boolean;
  disabled?: boolean;
  invalid?: boolean;
  /** 오류 문구 id (aria-describedby) */
  describedBy?: string;
}

const EMPTY = '--'; // 선택 안 함 (정의서에 없는 표시, 확정 필요)

export function TimeSelect({ value, onChange, label, required = false, disabled, invalid, describedBy }: TimeSelectProps) {
  const [parts, setParts] = useState<TimeParts>(() => toTimeParts(value));

  const change = (next: Partial<TimeParts>) => {
    const merged = { ...parts, ...next };
    setParts(merged);
    onChange(fromTimeParts(merged));
  };

  const common = {
    disabled,
    'aria-invalid': invalid || undefined,
    'aria-describedby': describedBy,
    className: 'ai-time__select',
  };

  return (
    <span className="ai-time" role="group" aria-label={label}>
      <select
        {...common}
        aria-label={`${label} 오전·오후`}
        value={parts.meridiem}
        onChange={(event) => change({ meridiem: event.target.value as Meridiem | '' })}
      >
        {!required && <option value="">{EMPTY}</option>}
        <option value="AM">오전</option>
        <option value="PM">오후</option>
      </select>
      <select
        {...common}
        aria-label={`${label} 시`}
        value={parts.hour}
        onChange={(event) => change({ hour: event.target.value })}
      >
        {!required && <option value="">{EMPTY}</option>}
        {HOUR_OPTIONS.map((hour) => (
          <option key={hour} value={hour}>
            {hour}
          </option>
        ))}
      </select>
      <span aria-hidden="true">:</span>
      <select
        {...common}
        aria-label={`${label} 분`}
        value={parts.minute}
        onChange={(event) => change({ minute: event.target.value })}
      >
        {!required && <option value="">{EMPTY}</option>}
        {MINUTE_OPTIONS.map((minute) => (
          <option key={minute} value={minute}>
            {minute}
          </option>
        ))}
      </select>
    </span>
  );
}
