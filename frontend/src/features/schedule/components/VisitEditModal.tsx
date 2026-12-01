/*
 * 방문 일정 수정 창 (SCH-04-01 날짜·방문시간·체류시간, SCH-04-02 고정 설정). Figma 없음, 기능정의서 기준.
 * - 지금 값이 채워진 채로 열림. 날짜 "1일차 10.20(월)", 방문시간 [오전/오후]·시(01~12)·분(00·05...55),
 *   체류시간 시간(0~12)·분(00·05...55). 저장은 24시간 값 HH:mm
 * - 고르는 동안 "끝나는 시각: 오전 11:30"과 고른 날짜의 일정 목록(시간순, 수정 중인 항목 표시)
 * - 겹침·이동시간·활동시간·자정 넘김은 창 안 [저장] 위에 경고(저장은 가능)
 * - 고정된 값(날짜 고정: 날짜 / 시간 고정: 날짜·시간)을 바꾸면 "고정을 풀어야 바꿀 수 있어요. 고정을 풀고 저장할까요?"
 *   -> [풀고 저장]이면 고정 해제와 변경을 한 번에 저장. 고정 선택을 직접 [고정 안 함]으로 바꿨으면 묻지 않음
 * - 날짜를 바꿀 때 그날 이미 25개면 그 날짜는 고를 수 없음
 * - 버튼 [저장], X로 닫기
 */
import { useId, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { Modal } from '../../../shared/components/Modal';
import { formatDateShort, formatTime } from '../../../shared/utils/date';
import type { TripDay } from '../../trip/api/tripApi';
import { dayWarnings, endTimeOf, MAX_VISITS_PER_DAY, toMinutes } from '../api/scheduleApi';
import type { PinType, ScheduleChange, TimetableDay, VisitItem, WarningVisit } from '../api/scheduleApi';

// 안내 문구 (기능정의서 SCH-04-01·SCH-04-02 그대로)
const MSG_PIN_CONFIRM = '고정을 풀어야 바꿀 수 있어요. 고정을 풀고 저장할까요?';
const MSG_STAY_RANGE = '체류시간은 10분~720분 사이로 입력해 주세요.';
const MSG_DAY_FULL = '그날은 이미 25개의 일정이 있어요.';
const PIN_OPTIONS: { value: PinType; label: string }[] = [
  { value: 'NONE', label: '고정 안 함' },
  { value: 'DATE', label: '날짜 고정' },
  { value: 'TIME', label: '시간 고정' },
];

const HOURS_12 = Array.from({ length: 12 }, (_, i) => i + 1); // 01~12
const MINUTES_5 = Array.from({ length: 12 }, (_, i) => i * 5); // 00·05...55
const STAY_HOURS = Array.from({ length: 13 }, (_, i) => i); // 0~12
const pad2 = (n: number) => String(n).padStart(2, '0');

/** "HH:mm" -> 오전/오후·시(1~12)·분 */
function splitTime(hhmm: string) {
  const hour = Number(hhmm.slice(0, 2));
  return { pm: hour >= 12, hour12: hour % 12 === 0 ? 12 : hour % 12, minute: Number(hhmm.slice(3, 5)) };
}

/** 오전/오후·시(1~12)·분 -> "HH:mm" */
function joinTime(pm: boolean, hour12: number, minute: number): string {
  const hour = (hour12 % 12) + (pm ? 12 : 0);
  return `${pad2(hour)}:${pad2(minute)}`;
}

export interface VisitEditModalProps {
  visit: VisitItem;
  currentDayNo: number; // 지금 이 방문이 있는 일차
  tripDays: TripDay[]; // 날짜 목록 ("1일차 10.20(월)")
  timetableDays: TimetableDay[]; // 고른 날짜의 일정 목록·개수·경고 계산용
  placeNameOf: (visit: VisitItem) => string; // 장소명 (구글은 받아 온 이름)
  saving: boolean;
  onSave: (change: ScheduleChange) => void;
  onClose: () => void;
}

export function VisitEditModal({
  visit,
  currentDayNo,
  tripDays,
  timetableDays,
  placeNameOf,
  saving,
  onSave,
  onClose,
}: VisitEditModalProps) {
  const ids = useId();
  const initial = splitTime(visit.startTime);
  const [dayNo, setDayNo] = useState(currentDayNo);
  const [pm, setPm] = useState(initial.pm);
  const [hour12, setHour12] = useState(initial.hour12);
  const [minute, setMinute] = useState(initial.minute);
  const [stayHours, setStayHours] = useState(Math.floor(visit.stayMinutes / 60));
  const [stayMinutes5, setStayMinutes5] = useState(visit.stayMinutes % 60);
  const [pinType, setPinType] = useState<PinType>(visit.pinType);
  const [confirmPin, setConfirmPin] = useState(false);

  const startTime = joinTime(pm, hour12, minute);
  const stayMinutes = stayHours * 60 + stayMinutes5;
  const stayInvalid = stayMinutes < 10 || stayMinutes > 720;
  const endTime = endTimeOf(startTime, stayMinutes);

  // 고른 날짜의 일정 목록: 수정 중인 항목을 바꾼 값으로 넣고 시간순으로 (같은 시각이면 먼저 추가된 것 앞)
  const targetDay = timetableDays.find((d) => d.dayNo === dayNo);
  const others = (targetDay?.visits ?? []).filter((v) => v.visitId !== visit.visitId);
  const preview: WarningVisit[] = [
    ...others.map((v) => ({ visitId: v.visitId, startTime: v.startTime, stayMinutes: v.stayMinutes, placeName: placeNameOf(v) })),
    { visitId: visit.visitId, startTime, stayMinutes, placeName: placeNameOf(visit) },
  ].sort((a, b) => toMinutes(a.startTime) - toMinutes(b.startTime) || a.visitId - b.visitId);
  const warnings = stayInvalid ? [] : (dayWarnings(preview, targetDay?.segments ?? []).get(visit.visitId) ?? []);

  // 고정이 막는 값을 바꿨는지 (지금 고정 기준). 고정 선택을 막지 않는 쪽으로 직접 바꿨으면 [풀고 저장]과 같다
  const dayChanged = dayNo !== currentDayNo;
  const timeChanged = startTime !== visit.startTime || stayMinutes !== visit.stayMinutes;
  const lockedByCurrent =
    (visit.pinType === 'TIME' && (dayChanged || timeChanged)) || (visit.pinType === 'DATE' && dayChanged);
  const lockedBySelected = (pinType === 'TIME' && (dayChanged || timeChanged)) || (pinType === 'DATE' && dayChanged);

  const buildChange = (release: boolean): ScheduleChange => ({
    type: 'UPDATE',
    visitId: visit.visitId,
    ...(dayChanged ? { dayNo } : {}),
    ...(startTime !== visit.startTime ? { startTime } : {}),
    ...(stayMinutes !== visit.stayMinutes ? { stayMinutes } : {}),
    // 고정 선택을 바꿨을 때만 보낸다. [풀고 저장]이면 고정 안 함
    ...(release ? { releasePin: true, pinType: lockedBySelected ? 'NONE' : pinType } : pinType !== visit.pinType ? { pinType } : {}),
  });

  const submit = () => {
    if (stayInvalid) return;
    if (lockedByCurrent && lockedBySelected) {
      setConfirmPin(true); // 고정을 그대로 둔 채 고정된 값을 바꿈
      return;
    }
    onSave(buildChange(lockedByCurrent)); // 고정 선택을 직접 풀었으면 풀기와 변경을 한 번에
  };

  return (
    <Modal
      open
      size="md"
      footer={
        <Button onClick={submit} disabled={stayInvalid} loading={saving} loadingText="저장 중...">
          저장
        </Button>
      }
    >
      <div className="visit-edit">
        <div className="visit-edit__header">
          <h2 className="visit-edit__title">{placeNameOf(visit)}</h2>
          <button type="button" className="visit-edit__close" aria-label="닫기" onClick={onClose} disabled={saving}>
            <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
              <path d="M3.5 3.5l9 9M12.5 3.5l-9 9" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
            </svg>
          </button>
        </div>

        <label className="visit-edit__field" htmlFor={`${ids}-day`}>
          <span className="visit-edit__label">날짜</span>
          <select id={`${ids}-day`} value={dayNo} onChange={(e) => setDayNo(Number(e.target.value))}>
            {tripDays.map((day) => {
              const count = timetableDays.find((d) => d.dayNo === day.dayNo)?.visits.length ?? 0;
              const full = day.dayNo !== currentDayNo && count >= MAX_VISITS_PER_DAY;
              return (
                <option key={day.dayNo} value={day.dayNo} disabled={full}>
                  {day.dayNo}일차 {formatDateShort(day.dayDate)}
                  {full ? ` (${MSG_DAY_FULL})` : ''}
                </option>
              );
            })}
          </select>
        </label>

        <div className="visit-edit__field">
          <span className="visit-edit__label">방문시간</span>
          <div className="visit-edit__selects">
            <select aria-label="오전/오후" value={pm ? 'PM' : 'AM'} onChange={(e) => setPm(e.target.value === 'PM')}>
              <option value="AM">오전</option>
              <option value="PM">오후</option>
            </select>
            <select aria-label="시" value={hour12} onChange={(e) => setHour12(Number(e.target.value))}>
              {HOURS_12.map((h) => (
                <option key={h} value={h}>
                  {pad2(h)}
                </option>
              ))}
            </select>
            <select aria-label="분" value={minute} onChange={(e) => setMinute(Number(e.target.value))}>
              {MINUTES_5.map((m) => (
                <option key={m} value={m}>
                  {pad2(m)}
                </option>
              ))}
            </select>
          </div>
        </div>

        <div className="visit-edit__field">
          <span className="visit-edit__label">체류시간</span>
          <div className="visit-edit__selects">
            <select aria-label="체류 시간" value={stayHours} onChange={(e) => setStayHours(Number(e.target.value))}>
              {STAY_HOURS.map((h) => (
                <option key={h} value={h}>
                  {h}시간
                </option>
              ))}
            </select>
            <select aria-label="체류 분" value={stayMinutes5} onChange={(e) => setStayMinutes5(Number(e.target.value))}>
              {MINUTES_5.map((m) => (
                <option key={m} value={m}>
                  {pad2(m)}분
                </option>
              ))}
            </select>
          </div>
        </div>
        {stayInvalid ? (
          <p className="visit-edit__error">{MSG_STAY_RANGE}</p>
        ) : (
          <p className="visit-edit__end">끝나는 시각: {formatTime(endTime)}</p>
        )}

        <fieldset className="visit-edit__field visit-edit__pins">
          <legend className="visit-edit__label">고정</legend>
          {PIN_OPTIONS.map((option) => (
            <label key={option.value} className="visit-edit__pin">
              <input
                type="radio"
                name={`${ids}-pin`}
                value={option.value}
                checked={pinType === option.value}
                onChange={() => setPinType(option.value)}
              />
              {option.label}
            </label>
          ))}
        </fieldset>

        <div className="visit-edit__field">
          <span className="visit-edit__label">
            {dayNo}일차 일정
          </span>
          <ol className="visit-edit__day-list">
            {preview.map((item) => (
              <li key={item.visitId} className={item.visitId === visit.visitId ? 'is-editing' : undefined}>
                {formatTime(item.startTime)}~{formatTime(endTimeOf(item.startTime, item.stayMinutes))} {item.placeName}
              </li>
            ))}
          </ol>
        </div>

        {/* 창 안 경고: [저장] 버튼 위 (저장은 막지 않음) */}
        {warnings.length > 0 && (
          <ul className="visit-edit__warnings">
            {warnings.map((warning, index) => (
              <li key={index}>{warning.message}</li>
            ))}
          </ul>
        )}
      </div>

      <ConfirmDialog
        open={confirmPin}
        message={MSG_PIN_CONFIRM}
        confirmLabel="풀고 저장"
        confirmLoading={saving}
        confirmLoadingText="저장 중..."
        onConfirm={() => onSave(buildChange(true))}
        onCancel={() => setConfirmPin(false)}
      />
    </Modal>
  );
}
