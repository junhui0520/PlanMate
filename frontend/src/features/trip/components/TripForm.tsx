/*
 * 여행 제목·인원·기간 입력 (TRP-01-01, Figma B-02). 생성·수정 같이 사용.
 * - 칸 순서: 여행 제목 -> (도시: 생성 화면만, cityField로 받음) -> 여행 인원 -> 여행 기간
 * - 칸을 벗어날 때마다 그 칸의 검사 결과를 칸 아래에 표시
 * - 모든 칸이 맞을 때만 제출 버튼 활성화
 * 서버 검사(TripCreateRequest·TripService)와 같은 규칙이다.
 */
import { useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { useToast } from '../../../shared/hooks/useToast';
import { formatDate } from '../../../shared/utils/date';
import { isBlank, replaceControlChars } from '../../../shared/utils/validation';
import './TripForm.css';

// ===== 규칙 값 (기능정의서 TRP-01-01) =====
const MAX_TITLE = 50;
const MIN_PEOPLE = 1;
const MAX_PEOPLE = 20;
const MAX_TRIP_DAYS = 7; // 11/13 결정

// ===== 안내 문구 (기능정의서 '예외·오류 안내 문구' 그대로) =====
const MSG_TITLE_REQUIRED = '여행 제목을 입력해 주세요.';
const MSG_TITLE_OVERFLOW = '50자까지만 입력돼요.';
const MSG_PEOPLE = '여행 인원은 1~20 사이의 정수로 입력해 주세요.';
const MSG_START_RANGE = '시작일은 오늘부터 1년 후까지 고를 수 있어요.';

/** 기간. 날짜는 서버와 같은 "YYYY-MM-DD" 글자 */
export interface Period {
  start: string | null;
  end: string | null;
}

/** 폼 값. 인원은 입력 중 빈칸을 허용하려고 글자로 들고 있다 */
export interface TripFormValue {
  title: string;
  peopleCount: string;
  period: Period;
}

/** 검사를 통과한 제출 값 (서버 TripCreateRequest의 칸들) */
export interface TripFormSubmit {
  title: string;
  peopleCount: number;
  startDate: string;
  endDate: string;
}

/** 칸별 오류 문구 (서버가 돌려준 오류를 화면이 넘길 때도 쓴다) */
export type TripFormErrors = Partial<Record<'title' | 'peopleCount' | 'period', string>>;

interface TripFormProps {
  value: TripFormValue;
  onChange: (value: TripFormValue) => void;
  timezone: string | null; // 여행지 IANA 시간대. null이면 기간 칸 비활성(도시를 아직 안 고름)
  cityField?: ReactNode; // 생성 화면만: 제목과 인원 사이에 넣을 도시 칸
  cityReady?: boolean; // 도시가 골라졌는지 (도시 칸이 없는 수정 화면은 true)
  serverErrors?: TripFormErrors;
  submitLabel: string; // 예: '여행 만들기'
  submittingLabel: string; // 예: '만드는 중...'
  submitting: boolean;
  onSubmit: (value: TripFormSubmit) => void;
}

// ===== 날짜 계산 =====
// 날짜는 "YYYY-MM-DD" 글자로 다룬다. 이 형식은 글자 비교(<, >)가 날짜 비교와 같다.
// 계산은 Date.UTC로 해서 브라우저 시간대·서머타임 영향을 받지 않는다.

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

function toUtc(iso: string): Date {
  const [year, month, day] = iso.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day));
}

function fromUtc(date: Date): string {
  return `${date.getUTCFullYear()}-${pad2(date.getUTCMonth() + 1)}-${pad2(date.getUTCDate())}`;
}

// 여행지 현지 오늘. 예) todayIn('Asia/Tokyo') -> "2026-11-28" (en-CA 형식이 YYYY-MM-DD)
function todayIn(timezone: string): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(
    new Date(),
  );
}

// n일 뒤. 예) addDays("2026-11-30", 1) -> "2026-12-01"
function addDays(iso: string, days: number): string {
  const date = toUtc(iso);
  date.setUTCDate(date.getUTCDate() + days);
  return fromUtc(date);
}

// 1년 후 = 다음 해 같은 날짜. 2/29는 다음 해에 없으면 2/28 (서버 LocalDate.plusYears(1)과 같음)
function oneYearLater(iso: string): string {
  const [year, month, day] = iso.split('-').map(Number);
  const lastDay = new Date(Date.UTC(year + 1, month, 0)).getUTCDate(); // 그 달의 마지막 날
  return `${year + 1}-${pad2(month)}-${pad2(Math.min(day, lastDay))}`;
}

// 여행 일수 = 종료일 - 시작일 + 1
function tripDays(start: string, end: string): number {
  return Math.round((toUtc(end).getTime() - toUtc(start).getTime()) / 86_400_000) + 1;
}

// "2026-11-20" -> "11.20(금)"
function formatShortDate(iso: string): string {
  return formatDate(iso).slice(5);
}

// 기간 표시 (기준값). "2026.11.20(금) ~ 11.23(월) · 4일", 연도가 바뀌면 종료일에도 연도
function formatPeriod(start: string, end: string): string {
  const endText = start.slice(0, 4) === end.slice(0, 4) ? formatShortDate(end) : formatDate(end);
  return `${formatDate(start)} ~ ${endText} · ${tripDays(start, end)}일`;
}

// 달력 한 달의 칸. 1일 앞의 빈칸은 null
function monthCells(year: number, month: number): (string | null)[] {
  const firstWeekday = new Date(Date.UTC(year, month - 1, 1)).getUTCDay(); // 0 = 일요일
  const lastDay = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const cells: (string | null)[] = Array.from({ length: firstWeekday }, () => null);
  for (let day = 1; day <= lastDay; day++) cells.push(`${year}-${pad2(month)}-${pad2(day)}`);
  return cells;
}

// ===== 칸별 검사 (오류 문구, 맞으면 undefined) =====

function checkTitle(title: string): string | undefined {
  if (isBlank(title)) return MSG_TITLE_REQUIRED;
  return undefined;
}

function checkPeople(peopleCount: string): string | undefined {
  const n = Number(peopleCount);
  if (peopleCount === '' || !Number.isInteger(n) || n < MIN_PEOPLE || n > MAX_PEOPLE) return MSG_PEOPLE;
  return undefined;
}

// 기간: 다 고르기 전에는 문구 없이 '미완성'. 도시를 바꿔 현지 오늘이 달라져 시작일이 범위를 벗어나면 문구
function checkPeriod(period: Period, timezone: string | null): { complete: boolean; error?: string } {
  const { start, end } = period;
  if (!start || !end || !timezone) return { complete: false };
  const today = todayIn(timezone);
  if (start < today || start > oneYearLater(today)) return { complete: false, error: MSG_START_RANGE };
  return { complete: true };
}

// ===== 화면 =====

export function TripForm({
  value,
  onChange,
  timezone,
  cityField,
  cityReady = true,
  serverErrors = {},
  submitLabel,
  submittingLabel,
  submitting,
  onSubmit,
}: TripFormProps) {
  const toast = useToast();
  // 한 번이라도 벗어난 칸 (벗어나기 전에는 오류를 보여 주지 않는다)
  const [touched, setTouched] = useState<{ title?: boolean; peopleCount?: boolean }>({});

  const titleError = checkTitle(value.title);
  const peopleError = checkPeople(value.peopleCount);
  const periodCheck = checkPeriod(value.period, timezone);
  const canSubmit = !titleError && cityReady && !peopleError && periodCheck.complete && !submitting;

  // 화면에 보여 줄 오류: 서버가 준 오류가 있으면 그것, 없으면 벗어난 칸의 검사 결과
  const shownTitleError = serverErrors.title ?? (touched.title ? titleError : undefined);
  const shownPeopleError = serverErrors.peopleCount ?? (touched.peopleCount ? peopleError : undefined);
  const shownPeriodError = serverErrors.period ?? periodCheck.error;

  const people = Number(value.peopleCount);

  const handleSubmit = () => {
    const { start, end } = value.period;
    if (!canSubmit || !start || !end) return;
    onSubmit({
      title: replaceControlChars(value.title).trim(),
      peopleCount: people,
      startDate: start,
      endDate: end,
    });
  };

  return (
    <form
      className="trip-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault(); // 브라우저 기본 제출(페이지 새로고침) 막기
        handleSubmit();
      }}
    >
      <Input
        label="여행 제목"
        placeholder="예: 도쿄 3박 4일 가족여행"
        value={value.title}
        // 붙여넣기로 들어온 줄바꿈·탭은 공백 1칸으로
        onValueChange={(title) => onChange({ ...value, title: replaceControlChars(title) })}
        maxChars={MAX_TITLE}
        showCount
        onOverflow={() => toast.show({ type: 'error', message: MSG_TITLE_OVERFLOW })}
        onBlur={() => setTouched((t) => ({ ...t, title: true }))}
        error={shownTitleError}
      />

      {cityField}

      <PeopleField
        value={value.peopleCount}
        onChange={(peopleCount) => onChange({ ...value, peopleCount })}
        onBlur={() => setTouched((t) => ({ ...t, peopleCount: true }))}
        error={shownPeopleError}
      />

      <PeriodField
        period={value.period}
        onPeriodChange={(period) => onChange({ ...value, period })}
        localToday={timezone ? todayIn(timezone) : null}
        error={shownPeriodError}
      />

      <Button type="submit" className="trip-form__submit" disabled={!canSubmit} loading={submitting} loadingText={submittingLabel}>
        {submitLabel}
      </Button>
    </form>
  );
}

// ===== 여행 인원 칸: [-] [숫자] [+] =====

interface PeopleFieldProps {
  value: string;
  onChange: (value: string) => void;
  onBlur: () => void;
  error?: string;
}

function PeopleField({ value, onChange, onBlur, error }: PeopleFieldProps) {
  const inputId = useId();
  const n = Number(value);
  return (
    <div className="trip-form__field">
      <label className="pm-field__label" htmlFor={inputId}>
        여행 인원
      </label>
      <div className="trip-form__stepper">
        <button
          type="button"
          className="trip-form__step"
          aria-label="인원 줄이기"
          disabled={value === '' || n <= MIN_PEOPLE}
          onClick={() => onChange(String(n - 1))}
        >
          −
        </button>
        <input
          id={inputId}
          className="pm-field__input trip-form__people"
          inputMode="numeric"
          value={value}
          // 숫자만 입력됨 (문자는 들어가지 않음), 최대 2자리
          onChange={(event) => onChange(event.target.value.replace(/\D/g, '').slice(0, 2))}
          onBlur={onBlur}
          aria-invalid={error ? true : undefined}
        />
        <button
          type="button"
          className="trip-form__step"
          aria-label="인원 늘리기"
          disabled={value !== '' && n >= MAX_PEOPLE}
          onClick={() => onChange(String(value === '' ? MIN_PEOPLE : n + 1))}
        >
          +
        </button>
      </div>
      {error && <p className="pm-field__error">{error}</p>}
    </div>
  );
}

// ===== 여행 기간 칸 + 달력 =====
// - 칸을 누르면 달력 하나가 열린다
// - 시작일 -> 종료일 순서로 누르면 사이 날짜가 이어서 표시되고, 칸에 기간이 채워진다
// - 시작일: 여행지 현지 오늘 ~ 1년 후 밖은 선택 불가
// - 종료일: 시작일보다 앞선 날짜와 시작일 + 6일 이후는 선택 불가
// - 기간을 다 고른 뒤 다른 날짜를 누르면 그 날짜부터 다시 고른다(종료일은 비움)
// - 종료일을 골라도 달력은 열려 있다(잘못 눌렀으면 바로 다시 고를 수 있게).
//   닫기: 달력 바깥 클릭, ESC, 기간 칸 다시 누르기

interface PeriodFieldProps {
  period: Period;
  onPeriodChange: (period: Period) => void;
  localToday: string | null;
  error?: string;
}

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];

function yearMonthOf(iso: string): { year: number; month: number } {
  return { year: Number(iso.slice(0, 4)), month: Number(iso.slice(5, 7)) };
}

function PeriodField({ period, onPeriodChange, localToday, error }: PeriodFieldProps) {
  const fieldId = useId();
  const wrapperRef = useRef<HTMLDivElement>(null); // 기간 칸 + 달력 전체
  const fieldRef = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(false);
  const [viewMonth, setViewMonth] = useState<{ year: number; month: number } | null>(null);

  // 달력이 열려 있는 동안만: 바깥을 누르거나 ESC를 누르면 닫는다
  useEffect(() => {
    if (!open) return;
    const handlePointerDown = (event: PointerEvent) => {
      // 누른 곳이 기간 칸·달력 안이 아니면 닫기
      if (wrapperRef.current && !wrapperRef.current.contains(event.target as Node)) setOpen(false);
    };
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false);
        fieldRef.current?.focus(); // 키보드 사용자가 길을 잃지 않게 기간 칸으로 돌아간다
      }
    };
    document.addEventListener('pointerdown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    // 달력이 닫히거나 화면을 떠나면 등록한 것을 지운다
    return () => {
      document.removeEventListener('pointerdown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [open]);

  const { start, end } = period;
  const disabled = localToday === null;
  const choosingEnd = start !== null && end === null; // 시작일만 고른 상태 = 이제 종료일 차례

  // 고를 수 있는 날짜 범위
  const startMax = localToday ? oneYearLater(localToday) : null;
  const endMax = start ? addDays(start, MAX_TRIP_DAYS - 1) : null; // 시작일 + 6일

  // 보고 있는 달 (처음엔 시작일이 있는 달, 없으면 오늘이 있는 달)
  const shown = viewMonth ?? yearMonthOf(start ?? localToday ?? '2000-01-01');
  // 달 이동 범위: 오늘이 있는 달 ~ (1년 후 + 6일)이 있는 달
  const monthIndex = (ym: { year: number; month: number }) => ym.year * 12 + ym.month - 1;
  const firstIndex = localToday ? monthIndex(yearMonthOf(localToday)) : monthIndex(shown);
  const lastIndex = startMax ? monthIndex(yearMonthOf(addDays(startMax, MAX_TRIP_DAYS - 1))) : monthIndex(shown);
  const moveMonth = (diff: number) => {
    const index = monthIndex(shown) + diff;
    setViewMonth({ year: Math.floor(index / 12), month: (index % 12) + 1 });
  };

  // 이 날짜를 지금 누를 수 있는지
  const isSelectable = (iso: string): boolean => {
    if (choosingEnd) return start !== null && endMax !== null && iso >= start && iso <= endMax;
    return localToday !== null && startMax !== null && iso >= localToday && iso <= startMax;
  };

  const handleDayClick = (iso: string) => {
    if (choosingEnd) {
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
    start && end ? `${formatShortDate(start)} ~ ${formatShortDate(end)} · ${tripDays(start, end)}일` : start ? `${formatShortDate(start)} ~` : '';

  return (
    <div className="trip-form__field" ref={wrapperRef}>
      <label className="pm-field__label" htmlFor={fieldId}>
        여행 기간
      </label>
      <button
        id={fieldId}
        ref={fieldRef}
        type="button"
        className="trip-form__period"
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

      {open && !disabled && (
        <div className="trip-form__calendar">
          <p className="trip-form__summary">{summary}</p>
          <div className="trip-form__nav">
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
          <div className="trip-form__grid">
            {WEEKDAYS.map((weekday) => (
              <span key={weekday} className="trip-form__weekday">
                {weekday}
              </span>
            ))}
            {monthCells(shown.year, shown.month).map((iso, index) =>
              iso === null ? (
                <span key={`blank-${index}`} />
              ) : (
                // 바깥 칸: 시작일~종료일 사이를 잇는 회색 띠 / 안쪽 버튼: 날짜 동그라미
                <div key={iso} className={['trip-form__cell', bandClass(iso)].filter(Boolean).join(' ')}>
                  <button
                    type="button"
                    className={['trip-form__day', iso === start || iso === end ? 'is-edge' : ''].filter(Boolean).join(' ')}
                    disabled={!isSelectable(iso)}
                    aria-pressed={iso === start || iso === end}
                    onClick={() => handleDayClick(iso)}
                  >
                    {Number(iso.slice(8))}
                  </button>
                </div>
              ),
            )}
          </div>
          <p className="trip-form__guide">
            시작일 → 종료일 순서로 누르면 사이 날짜가 이어서 표시되고, 입력 칸에 기간이 채워져요. 시작일은 오늘부터 1년
            후까지, 기간은 최대 7일까지 고를 수 있어요.
          </p>
        </div>
      )}
    </div>
  );
}

// 달력 아이콘 (기간 칸 오른쪽). 글자 대신 그림이라 화면 읽기 프로그램에는 숨긴다(칸 이름은 '여행 기간' 라벨)
function CalendarIcon() {
  return (
    <svg
      className="trip-form__period-icon"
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