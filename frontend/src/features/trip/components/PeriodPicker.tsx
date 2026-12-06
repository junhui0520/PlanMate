/*
 * 여행 기간 칸 + 달력 (TRP-01-01, Figma B-02). 여행 만들기·정보 수정·기간 변경 같이 사용 (TRP-01-01·03-01·03-03).
 * 날짜 표시·계산은 shared/utils/date.ts를 쓰고, 여행 규칙(시작일 범위, 최대 7일)은 여기서 정한다.
 */
import { useEffect, useId, useRef, useState } from 'react';
import { addDays, addYears, countDays, formatDate, formatDateShort, formatPeriod, toIsoDate } from '../../../shared/utils/date';
import './PeriodPicker.css';

/** 여행 기간 최대 일수 (TRP-01-01, 11/13 결정) */
const MAX_TRIP_DAYS = 7;

/** 기간. 날짜는 서버와 같은 "YYYY-MM-DD" 글자 */
export interface Period {
  start: string | null;
  end: string | null;
}

// 달력 한 달의 칸. 1일 앞의 빈칸은 null. 예) 2026년 12월은 1일이 화요일이라 앞에 빈칸 2개
function monthCells(year: number, month: number): (string | null)[] {
  const firstWeekday = new Date(Date.UTC(year, month - 1, 1)).getUTCDay(); // 0 = 일요일
  const lastDay = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const cells: (string | null)[] = Array.from({ length: firstWeekday }, () => null);
  for (let day = 1; day <= lastDay; day++) cells.push(`${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`);
  return cells;
}

// 동작
// - 칸을 누르면 달력 하나가 열린다
// - 시작일 -> 종료일 순서로 누르면 사이 날짜가 이어서 표시되고, 칸에 기간이 채워진다
// - 시작일: 여행지 현지 오늘 ~ 1년 후 밖은 선택 불가
// - 종료일: 시작일보다 앞선 날짜와 시작일 + 6일 이후는 선택 불가
// - 기간을 다 고른 뒤 다른 날짜를 누르면 그 날짜부터 다시 고른다(종료일은 비움)
// - 종료일을 골라도 달력은 열려 있다(잘못 눌렀으면 바로 다시 고를 수 있게).
//   닫기: 달력 바깥 클릭, ESC, 기간 칸 다시 누르기
// - 정보 수정(TRP-03-01): 원래 시작일(keepStart)은 범위 밖이어도 다시 고를 수 있다
//   (여행 중이거나 지난 여행도 시작일은 그대로 두고 종료일만 바꿀 수 있게, 기준값 '시작일 허용 범위')
// - 일수 고정(fixedDays, D 공개 여행 복제 PUB-07-01, 12/03 D 요청): 시작일만 누르면 종료일이 시작일 + (일수 - 1)로
//   같이 채워진다(onPeriodChange로 둘 다 돌려줌). 종료일을 따로 고르지 않는다
//   예) 3일짜리 여행 복제: 12/10을 누르면 { start: '2026-12-10', end: '2026-12-12' }

interface PeriodPickerProps {
  period: Period;
  onPeriodChange: (period: Period) => void;
  localToday: string | null;
  error?: string;
  keepStart?: string | null; // 정보 수정: 원래 시작일 (범위 밖이어도 고를 수 있음)
  readOnly?: boolean; // 조회 참여자: 칸 비활성
  fixedDays?: number; // 일수 고정 (1~7): 시작일만 고르고 종료일은 자동. 없으면 시작일 -> 종료일 순서로 고름
  label?: string; // 칸 이름. 기본 '여행 기간' (예: 복제 창은 '시작일')
  requiredMark?: boolean; // 칸 이름 옆 빨간 * (새 여행 만들기)
  inline?: boolean; // 새 여행 만들기(디자인2 B-02): 칸 없이 달력을 늘 펼쳐 둔다. 정보 수정·복제 창은 지금처럼 뜨는 달력
}

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];

function yearMonthOf(iso: string): { year: number; month: number } {
  return { year: Number(iso.slice(0, 4)), month: Number(iso.slice(5, 7)) };
}

export function PeriodPicker({
  period,
  onPeriodChange,
  localToday,
  error,
  keepStart = null,
  readOnly = false,
  fixedDays,
  label = '여행 기간',
  requiredMark = false,
  inline = false,
}: PeriodPickerProps) {
  const fieldId = useId();
  const wrapperRef = useRef<HTMLDivElement>(null); // 기간 칸 + 달력 전체
  const fieldRef = useRef<HTMLButtonElement>(null);
  const calendarRef = useRef<HTMLDivElement>(null);
  const [openState, setOpen] = useState(false);
  const open = inline || openState; // 펼친 달력은 늘 열려 있다
  const [deviceToday] = useState(() => toIsoDate(new Date())); // 이 기기의 오늘 (화면을 열 때 한 번)

  // 달력은 칸 아래에 떠서 겹친다. 여행 설정 창처럼 칸 아래 자리가 모자라 달력이 잘리면,
  // 달력이 다 보이도록 그 칸을 감싼 스크롤만 살짝 내린다(닫아도 스크롤은 그대로, 12/04)
  useEffect(() => {
    if (!open || inline) return;
    const reduceMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    calendarRef.current?.scrollIntoView({ block: 'nearest', behavior: reduceMotion ? 'auto' : 'smooth' });
  }, [open, inline]);
  const [viewMonth, setViewMonth] = useState<{ year: number; month: number } | null>(null);

  // 달력이 열려 있는 동안만: 바깥을 누르거나 ESC를 누르면 닫는다.
  // 누르는 순간(pointerdown)이 아니라 다 누른 뒤(click)에 닫는다. 누르는 순간 닫으면 달력이 접히면서 아래 [저장] 버튼이
  // 위로 올라가 버려서, 달력이 열린 채 [저장]을 한 번 누르면 저장이 안 되고 달력만 닫혔다(12/02)
  useEffect(() => {
    if (!open || inline) return;
    const handleOutsideClick = (event: MouseEvent) => {
      // 누른 곳이 기간 칸·달력 안이 아니면 닫기
      if (wrapperRef.current && !wrapperRef.current.contains(event.target as Node)) setOpen(false);
    };
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false);
        fieldRef.current?.focus(); // 키보드 사용자가 길을 잃지 않게 기간 칸으로 돌아간다
      }
    };
    document.addEventListener('click', handleOutsideClick);
    document.addEventListener('keydown', handleKeyDown);
    // 달력이 닫히거나 화면을 떠나면 등록한 것을 지운다
    return () => {
      document.removeEventListener('click', handleOutsideClick);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [open, inline]);

  const { start, end } = period;
  const disabled = readOnly || localToday === null;
  // 일수 고정이면 1~7일로 맞춘 일수, 아니면 null
  const fixed = fixedDays === undefined ? null : Math.min(Math.max(Math.trunc(fixedDays), 1), MAX_TRIP_DAYS);
  const choosingEnd = fixed === null && start !== null && end === null; // 시작일만 고른 상태 = 이제 종료일 차례

  // 고를 수 있는 날짜 범위
  const startMax = localToday ? addYears(localToday, 1) : null; // 1년 후 = 다음 해 같은 날짜
  const endMax = start ? addDays(start, MAX_TRIP_DAYS - 1) : null; // 시작일 + 6일

  // 보고 있는 달 (처음엔 시작일이 있는 달, 없으면 오늘이 있는 달)
  // 도시를 아직 안 골라 현지 오늘을 모르면 이 기기의 오늘 (펼친 달력은 그때도 보이고 날짜만 못 누른다)
  const shown = viewMonth ?? yearMonthOf(start ?? localToday ?? deviceToday);
  // 달 이동 범위: 오늘이 있는 달 ~ (1년 후 + 6일)이 있는 달
  const monthIndex = (ym: { year: number; month: number }) => ym.year * 12 + ym.month - 1;
  // 원래 시작일이 오늘보다 앞이면 그 달까지 돌아갈 수 있게
  const firstMonth = keepStart && localToday && keepStart < localToday ? keepStart : localToday;
  const firstIndex = firstMonth ? monthIndex(yearMonthOf(firstMonth)) : monthIndex(shown);
  const lastIndex = startMax ? monthIndex(yearMonthOf(addDays(startMax, MAX_TRIP_DAYS - 1))) : monthIndex(shown);
  const moveMonth = (diff: number) => {
    const index = monthIndex(shown) + diff;
    setViewMonth({ year: Math.floor(index / 12), month: (index % 12) + 1 });
  };

  // 이 날짜를 지금 누를 수 있는지
  const isSelectable = (iso: string): boolean => {
    if (choosingEnd) return start !== null && endMax !== null && iso >= start && iso <= endMax;
    if (iso === keepStart) return true; // 정보 수정: 원래 시작일은 그대로 고를 수 있음
    return localToday !== null && startMax !== null && iso >= localToday && iso <= startMax;
  };

  const handleDayClick = (iso: string) => {
    if (fixed !== null) {
      onPeriodChange({ start: iso, end: addDays(iso, fixed - 1) }); // 일수 고정: 시작일과 종료일을 같이 (달력은 열어 둔다)
    } else if (choosingEnd) {
      onPeriodChange({ start, end: iso }); // 기간 완성 -> 칸에 바로 반영 (달력은 열어 둔다)
    } else {
      onPeriodChange({ start: iso, end: null }); // 새 시작일 (종료일은 비움)
    }
  };

  // 회색 띠: 시작일은 오른쪽 절반, 종료일은 왼쪽 절반, 사이 날짜는 칸 전체 (당일치기는 띠 없음)
  const bandClass = (iso: string): string => {
    if (!start || !end || start === end) return '';
    if (iso === start) return 'is-band-start';
    if (iso === end) return 'is-band-end';
    if (iso > start && iso < end) return 'is-band';
    return '';
  };

  const fieldText = start && end ? formatPeriod(start, end) : start ? `${formatDate(start)} ~` : '';
  const summary =
    start && end ? `${formatDateShort(start)} ~ ${formatDateShort(end)} · ${countDays(start, end)}일` : start ? `${formatDateShort(start)} ~` : '';

  const labelText = (
    <>
      {label}
      {requiredMark && (
        <span className="pm-field__required" aria-hidden="true">
          *
        </span>
      )}
    </>
  );

  // 펼친 달력(B-02): 칸 이름 -> 고른 기간(크게) -> 달력. 누를 칸이 없어서 이름은 label 대신 글자로 둔다
  if (inline) {
    return (
      <div className="trip-period trip-period--inline" role="group" aria-labelledby={fieldId}>
        <p id={fieldId} className="pm-field__label">
          {labelText}
        </p>
        <p className="trip-period__range" aria-live="polite">
          {summary}
        </p>
        {error && <p className="pm-field__error">{error}</p>}
        {renderCalendar(false)}
      </div>
    );
  }

  return (
    <div className="trip-period" ref={wrapperRef}>
      <label className="pm-field__label" htmlFor={fieldId}>
        {labelText}
      </label>
      <button
        id={fieldId}
        ref={fieldRef}
        type="button"
        className="trip-period__field"
        disabled={disabled}
        aria-expanded={open}
        aria-invalid={error ? true : undefined}
        onClick={() => {
          setViewMonth(null); // 열 때마다 시작일(없으면 오늘)이 있는 달부터
          setOpen((value) => !value);
        }}
      >
        <span>{fieldText}</span>
        <CalendarIcon />
      </button>
      {error && <p className="pm-field__error">{error}</p>}

      {open && !disabled && renderCalendar(true)}
    </div>
  );

  // 달력 본문. 뜨는 달력은 맨 위에 고른 기간을 한 줄 보여 준다(펼친 달력은 위에 크게 따로 있음)
  function renderCalendar(popup: boolean) {
    return (
      <div className={popup ? 'trip-period__calendar' : 'trip-period__calendar trip-period__calendar--inline'} ref={popup ? calendarRef : undefined}>
        {popup && <p className="trip-period__summary">{summary}</p>}
        <div className="trip-period__nav">
          <button type="button" onClick={() => moveMonth(-1)} disabled={monthIndex(shown) <= firstIndex} aria-label="이전 달">
            &lt;
          </button>
          <strong>
            {shown.year}년 {shown.month}월
          </strong>
          <button type="button" onClick={() => moveMonth(1)} disabled={monthIndex(shown) >= lastIndex} aria-label="다음 달">
            &gt;
          </button>
        </div>
        <div className="trip-period__grid">
          {WEEKDAYS.map((weekday) => (
            <span key={weekday} className="trip-period__weekday">
              {weekday}
            </span>
          ))}
          {monthCells(shown.year, shown.month).map((iso, index) =>
            iso === null ? (
              <span key={`blank-${index}`} />
            ) : (
              // 바깥 칸: 시작일~종료일 사이를 잇는 회색 띠 / 안쪽 버튼: 날짜 동그라미
              <div key={iso} className={['trip-period__cell', bandClass(iso)].filter(Boolean).join(' ')}>
                <button
                  type="button"
                  className={['trip-period__day', iso === start || iso === end ? 'is-edge' : ''].filter(Boolean).join(' ')}
                  disabled={disabled || !isSelectable(iso)}
                  aria-pressed={iso === start || iso === end}
                  onClick={() => handleDayClick(iso)}
                >
                  {Number(iso.slice(8))}
                </button>
              </div>
            ),
          )}
        </div>
        {/* 펼친 달력(B-02)은 디자인대로 안내 문구 없이: 못 고르는 날짜는 흐리게 보인다 */}
        {!popup ? null : fixed === null ? (
          <p className="trip-period__guide">
            시작일 → 종료일 순서로 누르면 사이 날짜가 이어서 표시되고, 입력 칸에 기간이 채워져요. 시작일은 오늘부터 1년
            후까지, 기간은 최대 7일까지 고를 수 있어요.
          </p>
        ) : (
          <p className="trip-period__guide">시작일을 누르면 {fixed}일 기간이 채워져요. 시작일은 오늘부터 1년 후까지 고를 수 있어요.</p>
        )}
      </div>
    );
  }
}

// 달력 아이콘 (기간 칸 오른쪽). 글자 대신 그림이라 화면 읽기 프로그램에는 숨긴다(칸 이름은 '여행 기간' 라벨)
function CalendarIcon() {
  return (
    <svg
      className="trip-period__icon"
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <rect x="3" y="5" width="18" height="16" rx="2" />
      <path d="M3 10h18M8 3v4M16 3v4" />
    </svg>
  );
}