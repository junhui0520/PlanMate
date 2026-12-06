/*
 * 여행 제목·인원·기간 입력 (TRP-01-01, Figma B-02). 생성·수정 같이 사용.
 * - 칸 순서: 여행 제목 -> (도시: 생성 화면만, cityField로 받음) -> 여행 인원 -> 여행 기간
 * - 칸을 벗어날 때마다 그 칸의 검사 결과를 칸 아래에 표시
 * - 모든 칸이 맞을 때만 제출 버튼 활성화
 * 서버 검사(TripCreateRequest·TripService)와 같은 규칙이다. 기간 칸·달력은 PeriodPicker.
 */
import { useId, useState } from 'react';
import type { ReactNode } from 'react';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { useToast } from '../../../shared/hooks/useToast';
import { addYears, todayIn } from '../../../shared/utils/date';
import { isBlank, replaceControlChars } from '../../../shared/utils/validation';
import { PeriodPicker } from './PeriodPicker';
import type { Period } from './PeriodPicker';
import './TripForm.css';

// ===== 규칙 값 (기능정의서 TRP-01-01) =====
const MAX_TITLE = 50;
const MIN_PEOPLE = 1;
const MAX_PEOPLE = 20;

// ===== 안내 문구 (기능정의서 '예외·오류 안내 문구' 그대로) =====
const MSG_TITLE_REQUIRED = '여행 제목을 입력해 주세요.';
const MSG_TITLE_OVERFLOW = '50자까지만 입력돼요.';
const MSG_PEOPLE = '여행 인원은 1~20 사이의 정수로 입력해 주세요.';
const MSG_START_RANGE = '시작일은 오늘부터 1년 후까지 고를 수 있어요.';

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
  // ===== 정보 수정(TRP-03-01)에서만 =====
  keepStart?: string | null; // 원래 시작일: 그대로 두면 시작일 범위 검사 안 함
  changed?: boolean; // 바뀐 내용이 있는지 (없으면 저장 버튼 비활성). 기본 true
  readOnly?: boolean; // 조회 참여자: 모든 칸과 버튼 비활성
  requiredMarks?: boolean; // 새 여행 만들기: 칸 이름 옆 빨간 * (TRP-01-01, Figma B-02)
  peopleNotice?: string; // 인원 칸 아래 영향 안내 (예: "1인 기준 경비 항목 3개의 금액이 다시 계산돼요.")
  // 정보 수정 창: [저장]을 오른쪽 아래에 작게. [취소]는 없앴다(12/03, 창을 닫으면 어차피 저장 안 됨, Figma B-09)
  submitAtRight?: boolean;
  // 새 여행 만들기(디자인2 B-02): 왼쪽에 제목·도시·인원, 오른쪽에 펼친 달력과 큰 [여행 만들기 →]. 칸마다 흰 조각
  createLayout?: boolean;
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
// 정보 수정에서 원래 시작일(keepStart)을 그대로 두면 시작일 범위는 보지 않는다 (기준값 '시작일 허용 범위')
function checkPeriod(period: Period, timezone: string | null, keepStart: string | null): { complete: boolean; error?: string } {
  const { start, end } = period;
  if (!start || !end || !timezone) return { complete: false };
  if (start === keepStart) return { complete: true };
  const today = todayIn(timezone);
  if (start < today || start > addYears(today, 1)) return { complete: false, error: MSG_START_RANGE };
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
  keepStart = null,
  changed = true,
  readOnly = false,
  requiredMarks = false,
  peopleNotice,
  submitAtRight = false,
  createLayout = false,
}: TripFormProps) {
  const toast = useToast();
  // 한 번이라도 벗어난 칸 (벗어나기 전에는 오류를 보여 주지 않는다)
  const [touched, setTouched] = useState<{ title?: boolean; peopleCount?: boolean }>({});

  const titleError = checkTitle(value.title);
  const peopleError = checkPeople(value.peopleCount);
  const periodCheck = checkPeriod(value.period, timezone, keepStart);
  const canSubmit =
    !readOnly && changed && !titleError && cityReady && !peopleError && periodCheck.complete && !submitting;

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
      className={createLayout ? 'trip-form trip-form--create' : 'trip-form'}
      noValidate
      onSubmit={(event) => {
        event.preventDefault(); // 브라우저 기본 제출(페이지 새로고침) 막기
        handleSubmit();
      }}
    >
      {createLayout ? (
        <>
          <div className="trip-form__col">
            <div className="trip-form__piece">
            <Input
              label="여행 제목"
              requiredMark={requiredMarks}
              placeholder="예: 도쿄 3박 4일 가족여행"
              value={value.title}
              // 붙여넣기로 들어온 줄바꿈·탭은 공백 1칸으로
              onValueChange={(title) => onChange({ ...value, title: replaceControlChars(title) })}
              maxChars={MAX_TITLE}
              showCount
              onOverflow={() => toast.show({ type: 'error', message: MSG_TITLE_OVERFLOW })}
              onBlur={() => setTouched((t) => ({ ...t, title: true }))}
              error={shownTitleError}
              disabled={readOnly}
            />
            </div>
            <div className="trip-form__piece">{cityField}</div>
            <div className="trip-form__piece trip-form__piece--people">
            <PeopleField
              value={value.peopleCount}
              onChange={(peopleCount) => onChange({ ...value, peopleCount })}
              onBlur={() => setTouched((t) => ({ ...t, peopleCount: true }))}
              error={shownPeopleError}
              requiredMark={requiredMarks}
              notice={shownPeopleError ? undefined : peopleNotice}
              readOnly={readOnly}
            />
            </div>
          </div>
          <div className="trip-form__col">
            <div className="trip-form__piece trip-form__piece--period">
            <PeriodPicker
              period={value.period}
              onPeriodChange={(period) => onChange({ ...value, period })}
              localToday={timezone ? todayIn(timezone) : null}
              error={shownPeriodError}
              keepStart={keepStart}
              readOnly={readOnly}
              requiredMark={requiredMarks}
              inline
            />
            </div>
            <Button type="submit" className="trip-form__submit--big" disabled={!canSubmit} loading={submitting} loadingText={submittingLabel}>
              {submitLabel} →
            </Button>
          </div>
        </>
      ) : (
        <>
          <Input
            label="여행 제목"
            requiredMark={requiredMarks}
            placeholder="예: 도쿄 3박 4일 가족여행"
            value={value.title}
            // 붙여넣기로 들어온 줄바꿈·탭은 공백 1칸으로
            onValueChange={(title) => onChange({ ...value, title: replaceControlChars(title) })}
            maxChars={MAX_TITLE}
            showCount
            onOverflow={() => toast.show({ type: 'error', message: MSG_TITLE_OVERFLOW })}
            onBlur={() => setTouched((t) => ({ ...t, title: true }))}
            error={shownTitleError}
            disabled={readOnly}
          />

          {cityField}

          <PeopleField
            value={value.peopleCount}
            onChange={(peopleCount) => onChange({ ...value, peopleCount })}
            onBlur={() => setTouched((t) => ({ ...t, peopleCount: true }))}
            error={shownPeopleError}
            requiredMark={requiredMarks}
            notice={shownPeopleError ? undefined : peopleNotice}
            readOnly={readOnly}
          />

          <PeriodPicker
            period={value.period}
            onPeriodChange={(period) => onChange({ ...value, period })}
            localToday={timezone ? todayIn(timezone) : null}
            error={shownPeriodError}
            keepStart={keepStart}
            readOnly={readOnly}
            requiredMark={requiredMarks}
          />

          {submitAtRight ? (
            // 정보 수정: 오른쪽 아래 [취소] [저장] (Figma B-09)
            <div className="trip-form__actions">
              <Button type="submit" disabled={!canSubmit} loading={submitting} loadingText={submittingLabel}>
                {submitLabel}
              </Button>
            </div>
          ) : (
            <Button type="submit" className="trip-form__submit" disabled={!canSubmit} loading={submitting} loadingText={submittingLabel}>
              {submitLabel}
            </Button>
          )}
        </>
      )}
    </form>
  );
}

// ===== 여행 인원 칸: [-] [숫자] [+] =====

interface PeopleFieldProps {
  value: string;
  onChange: (value: string) => void;
  onBlur: () => void;
  error?: string;
  notice?: string;
  readOnly?: boolean;
  requiredMark?: boolean;
}

function PeopleField({
  value,
  onChange,
  onBlur,
  error,
  notice,
  readOnly = false,
  requiredMark = false,
}: PeopleFieldProps) {
  const inputId = useId();
  const n = Number(value);
  return (
    <div className="trip-form__field">
      <label className="pm-field__label" htmlFor={inputId}>
        여행 인원
        {requiredMark && (
          <span className="pm-field__required" aria-hidden="true">
            *
          </span>
        )}
      </label>
      <div className="trip-form__stepper">
        <button
          type="button"
          className="trip-form__step"
          aria-label="인원 줄이기"
          disabled={readOnly || value === '' || n <= MIN_PEOPLE}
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
          disabled={readOnly}
        />
        <button
          type="button"
          className="trip-form__step"
          aria-label="인원 늘리기"
          disabled={readOnly || (value !== '' && n >= MAX_PEOPLE)}
          onClick={() => onChange(String(value === '' ? MIN_PEOPLE : n + 1))}
        >
          +
        </button>
      </div>
      {error && <p className="pm-field__error">{error}</p>}
      {notice && <p className="trip-form__notice">{notice}</p>}
    </div>
  );
}