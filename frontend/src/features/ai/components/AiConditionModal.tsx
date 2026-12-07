/*
 * AI 추천 조건 설정 창 (AIT-01-01). 여행 화면 AI 추천 아이콘(동그라미 안 'AI')을 누르면 화면 가운데 크게 연다.
 * 부르는 쪽이 열 때만 그린다: {open && <AiConditionModal trip={trip} onClose={...} onSubmit={...} />}
 * (열 때마다 새로 그려져서 조건이 기본값으로 시작한다. 조건은 저장하지 않고 다른 참여자와 공유하지 않는다.
 *  같은 추천 흐름에서 [다시 추천]으로 다시 열 때만 방금 쓴 조건(initialCondition)으로 시작한다)
 *
 * 기능정의서 v34 그대로
 * - 여행 정보(도시·기간·인원)는 읽기 전용, 위쪽 요약 "후보 12곳 · 필수 3곳 · 고정 2건"
 * - 기본 이동수단 [대중교통+도보] [자동차] (처음엔 여행 값, 이번 추천에만 사용, 여행 값은 바꾸지 않음)
 * - 일정 밀도 [여유] [보통] [알참] (처음엔 보통), 고른 밀도의 안내 문구를 버튼 바로 아래
 * - 하루 활동 시작·종료 (처음엔 09:00~22:00), 첫날 도착 장소·시각(필수), 마지막 날 출발 장소·시각(선택), 숙소(선택)
 *   시각은 [오전/오후]·시·분 선택 목록, 장소는 장소 검색으로만
 * - 오류는 해당 칸 아래. 모순된 조건이면 추천을 요청하지 않는다
 * - 조회 참여자: 모든 칸 읽기 전용, [추천받기] 없음
 * - [추천받기]는 공동 후보가 1곳 이상일 때만 누를 수 있다(AIT-02-01)
 * - 1분이 지나지 않았으면(AIT-07-01) [추천받기] 비활성 + 버튼 아래 "n초 뒤에 다시 추천받을 수 있어요"(1초마다 줄어듦)
 *
 * 확정 필요(정의서에 없는 문구): 창 제목 "AI 추천 조건", 칸 이름, 여행 정보 한 줄 형식,
 *   요약을 불러오지 못했을 때 "후보 정보를 불러오지 못했어요." [다시 시도], 당일치기 도착·출발 오류 문구
 * 추천 요청·미리보기·적용 흐름은 AiRecommend.tsx가 이 창을 열어 이어 간다
 */
import { useEffect, useId, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { formatPeriod } from '../../../shared/utils/date';
import { TRAVEL_MODE_TEXT } from '../../route/api/routeApi';
import { getCandidates, getTimetable } from '../../schedule/api/scheduleApi';
import type { TripDetailResponse } from '../../trip/api/tripApi';
import {
  AI_DENSITY_OPTIONS,
  canRequestAi,
  defaultAiCondition,
  validateAiCondition,
  waitText,
} from '../api/aiApi';
import type { AiCondition, AiConditionErrors } from '../api/aiApi';
import { PlacePicker } from './PlacePicker';
import { TimeSelect } from './TimeSelect';
import './AiConditionModal.css';

export interface AiConditionModalProps {
  trip: TripDetailResponse;
  onClose: () => void;
  /** [추천받기]: 검사를 통과한 조건 (저장하지 않음) */
  onSubmit: (condition: AiCondition) => void;
  /** 처음 값. 없으면 기본값(밀도 보통, 09:00~22:00, 여행 이동수단) */
  initialCondition?: AiCondition | null;
  /** AIT-07-01 다시 추천받을 수 있을 때까지 남은 초 (0이면 누를 수 있음) */
  waitSeconds?: number;
}

// 확정 필요 문구
const TITLE = 'AI 추천 조건';
const MSG_SUMMARY_FAILED = '후보 정보를 불러오지 못했어요.';

/** 위쪽 요약 숫자: 공동 후보·필수 방문 후보·고정 일정(날짜 고정 + 시간 고정) */
interface Summary {
  candidates: number;
  required: number;
  pinned: number;
}

type SummaryState = { status: 'loading' } | { status: 'done'; summary: Summary } | { status: 'error' };

export function AiConditionModal({ trip, onClose, onSubmit, initialCondition, waitSeconds = 0 }: AiConditionModalProps) {
  const idBase = useId();
  const canEdit = canRequestAi(trip.myRole);
  const dayCount = trip.days.length;
  const [condition, setCondition] = useState<AiCondition>(() => initialCondition ?? defaultAiCondition(trip.travelMode));
  const [tried, setTried] = useState(false); // [추천받기]를 한 번 누른 뒤부터 오류를 바로 보여 준다
  const [summaryState, setSummaryState] = useState<SummaryState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  // 요약: 공동 후보 목록(B)과 시간표(B)에서 센다. 창을 열 때마다 새로 센다
  useEffect(() => {
    let active = true;
    Promise.all([getCandidates(trip.tripId), getTimetable(trip.tripId)])
      .then(([candidates, timetable]) => {
        if (!active) return;
        const pinned = timetable.days.reduce(
          (count, day) => count + day.visits.filter((visit) => visit.pinType !== 'NONE').length,
          0,
        );
        setSummaryState({
          status: 'done',
          summary: {
            candidates: candidates.length,
            required: candidates.filter((candidate) => candidate.required).length,
            pinned,
          },
        });
      })
      .catch((error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return;
        setSummaryState({ status: 'error' });
      });
    return () => {
      active = false;
    };
  }, [trip.tripId, reloadKey]);

  const errors: AiConditionErrors = tried ? validateAiCondition(condition, dayCount) : {};
  const update = (next: Partial<AiCondition>) => setCondition((prev) => ({ ...prev, ...next }));
  const hasCandidates = summaryState.status === 'done' && summaryState.summary.candidates > 0;
  const density = AI_DENSITY_OPTIONS.find((option) => option.value === condition.density);

  const submit = () => {
    if (waitSeconds > 0) return;
    setTried(true);
    if (Object.keys(validateAiCondition(condition, dayCount)).length > 0) return;
    onSubmit(condition);
  };

  const errorId = (field: keyof AiConditionErrors) => `${idBase}-${field}-error`;
  const fieldError = (field: keyof AiConditionErrors) =>
    errors[field] ? (
      <p id={errorId(field)} className="ai-condition__error">
        {errors[field]}
      </p>
    ) : null;

  return (
    <Modal
      open
      title={TITLE}
      size="lg"
      footer={
        <div className="ai-condition__footer">
          <div className="ai-condition__buttons">
            <Button variant="secondary" onClick={onClose}>
              {canEdit ? '취소' : '닫기'}
            </Button>
            {canEdit && (
              <Button onClick={submit} disabled={!hasCandidates || waitSeconds > 0}>
                추천받기
              </Button>
            )}
          </div>
          {canEdit && waitSeconds > 0 && (
            <p className="ai-condition__wait" role="status">
              {waitText(waitSeconds)}
            </p>
          )}
        </div>
      }
    >
      <div className="ai-condition">
        {/* 여행 정보 (읽기 전용) + 요약 */}
        <section className="ai-condition__trip">
          <p className="ai-condition__trip-info">
            {trip.city.nameKo} · {formatPeriod(trip.startDate, trip.endDate)} · {trip.peopleCount}명
          </p>
          {summaryState.status === 'loading' && <Loading variant="line" count={1} />}
          {summaryState.status === 'done' && (
            <p className="ai-condition__summary">
              후보 {summaryState.summary.candidates}곳 · 필수 {summaryState.summary.required}곳 · 고정{' '}
              {summaryState.summary.pinned}건
            </p>
          )}
          {summaryState.status === 'error' && (
            <p className="ai-condition__summary" role="alert">
              {MSG_SUMMARY_FAILED}{' '}
              <Button
                variant="text"
                onClick={() => {
                  setSummaryState({ status: 'loading' });
                  setReloadKey((key) => key + 1);
                }}
              >
                다시 시도
              </Button>
            </p>
          )}
        </section>

        <Field label="기본 이동수단" inline>
          <div className="ai-condition__options" role="group" aria-label="기본 이동수단">
            {TRAVEL_MODE_TEXT.options.map((option) => (
              <OptionButton
                key={option.mode}
                selected={condition.travelMode === option.mode}
                disabled={!canEdit}
                onClick={() => update({ travelMode: option.mode })}
              >
                {option.label}
              </OptionButton>
            ))}
          </div>
        </Field>

        <Field label="일정 밀도" inline>
          <div className="ai-condition__options" role="group" aria-label="일정 밀도">
            {AI_DENSITY_OPTIONS.map((option) => (
              <OptionButton
                key={option.value}
                selected={condition.density === option.value}
                disabled={!canEdit}
                onClick={() => update({ density: option.value })}
              >
                {option.label}
              </OptionButton>
            ))}
          </div>
          {density && <p className="ai-condition__hint">{density.guide}</p>}
        </Field>

        <Field label="하루 활동시간">
          <div className="ai-condition__row">
            <TimeSelect
              label="활동 시작 시각"
              required
              value={condition.activityStart}
              onChange={(value) => value && update({ activityStart: value })}
              disabled={!canEdit}
              invalid={Boolean(errors.activity)}
              describedBy={errors.activity ? errorId('activity') : undefined}
            />
            <span aria-hidden="true">~</span>
            <TimeSelect
              label="활동 종료 시각"
              required
              value={condition.activityEnd}
              onChange={(value) => value && update({ activityEnd: value })}
              disabled={!canEdit}
              invalid={Boolean(errors.activity)}
              describedBy={errors.activity ? errorId('activity') : undefined}
            />
          </div>
          {fieldError('activity')}
        </Field>

        <Field label="첫날 도착" required>
          <PlacePicker
            tripId={trip.tripId}
            label="첫날 도착 장소"
            value={condition.arrivalPlace}
            onChange={(place) => update({ arrivalPlace: place })}
            disabled={!canEdit}
          />
          <TimeSelect
            label="첫날 도착 시각"
            value={condition.arrivalTime}
            onChange={(value) => update({ arrivalTime: value })}
            disabled={!canEdit}
            invalid={Boolean(errors.arrival) || (Boolean(errors.arrivalRequired) && condition.arrivalTime === null)}
            describedBy={errors.arrival ? errorId('arrival') : errors.arrivalRequired ? errorId('arrivalRequired') : undefined}
          />
          {fieldError('arrival')}
          {fieldError('arrivalRequired')}
        </Field>

        <Field label="마지막 날 출발 (선택)">
          <PlacePicker
            tripId={trip.tripId}
            label="마지막 날 출발 장소"
            value={condition.departurePlace}
            onChange={(place) => update({ departurePlace: place })}
            disabled={!canEdit}
          />
          <TimeSelect
            label="마지막 날 출발 시각"
            value={condition.departureTime}
            onChange={(value) => update({ departureTime: value })}
            disabled={!canEdit}
            invalid={Boolean(errors.departure)}
            describedBy={errors.departure ? errorId('departure') : undefined}
          />
          {fieldError('departure')}
        </Field>

        <Field label="숙소 (선택)">
          <PlacePicker
            tripId={trip.tripId}
            label="숙소"
            value={condition.lodgingPlace}
            onChange={(place) => update({ lodgingPlace: place })}
            disabled={!canEdit}
          />
        </Field>
      </div>
    </Modal>
  );
}

// 칸 하나 (디자인2 C-07): 이름은 위, 입력은 아래. inline = 이름 왼쪽·버튼 묶음 오른쪽 한 줄 (이동수단·일정 밀도)
function Field({
  label,
  inline = false,
  required = false,
  children,
}: {
  label: string;
  inline?: boolean;
  required?: boolean;
  children: ReactNode;
}) {
  return (
    <div className={`ai-condition__field${inline ? ' ai-condition__field--inline' : ''}`}>
      <span className="ai-condition__label">
        {label}
        {/* 빨간 *는 모양만. 빈칸 확인은 추천받기 때 오류 문구로 알린다 */}
        {required && (
          <span className="ai-condition__required" aria-hidden="true">
            *
          </span>
        )}
      </span>
      <div className="ai-condition__control">{children}</div>
    </div>
  );
}

// 하나만 고르는 버튼 (이동수단·일정 밀도). 고른 쪽은 채움
function OptionButton({
  selected,
  disabled,
  onClick,
  children,
}: {
  selected: boolean;
  disabled: boolean;
  onClick: () => void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      className={`ai-condition__option${selected ? ' ai-condition__option--selected' : ''}`}
      aria-pressed={selected}
      disabled={disabled}
      onClick={onClick}
    >
      {children}
    </button>
  );
}
