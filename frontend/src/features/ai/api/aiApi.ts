/*
 * AI 일정 추천 (AIT-01~07) 서버 호출과 화면 도우미. 약속: contracts/ai.yaml
 * - 추천 조건(AIT-01-01): 모양·기본값·검사. 조건은 저장하지 않는다(다른 참여자와 공유하지 않음)
 * - 추천 요청(AIT-02): 서버가 추천안을 만들어 돌려준다(저장하지 않음, 화면이 들고 있음)
 * - 생성 상태(AIT-07-01): 같은 회원 1분 간격, 같은 요청 식별값 한 번만, 생성 중 지금 단계(progress)
 * - 미리보기(AIT-05-01) 문구·도우미, 적용(AIT-06-01): 받은 추천안을 그대로 다시 보낸다
 * 서버도 같은 규칙으로 다시 검사한다. 여기 검사는 칸 아래 오류 문구·버튼 상태를 바로 보여 주기 위한 것이다.
 */
import { api, ApiError } from '../../../shared/api/client';
import { formatTime } from '../../../shared/utils/date';
import type { PlaceCategory } from '../../place/api/placeApi';
import { segmentLineText, TRAVEL_MODE_TEXT } from '../../route/api/routeApi';
import { ACTIVITY_END, ACTIVITY_START } from '../../schedule/api/scheduleApi';
import type { PinType, PlaceNameLoad, TimetableDay, TimetableResponse } from '../../schedule/api/scheduleApi';
import type { TravelMode } from '../../trip/api/tripApi';

// ===== 추천 조건 (AIT-01-01) =====

/** 일정 밀도: 여유(하루 3곳) / 보통(4~5곳) / 알참(6곳 이상) */
export type AiDensity = 'RELAXED' | 'NORMAL' | 'PACKED';

/**
 * 일정 밀도 버튼과 버튼 아래 안내 문구.
 * 정의서 예시는 보통 하나("보통: 하루에 장소 4~5곳씩 일정에 들어가요.")라 여유·알참 문구는 같은 형식으로 썼다(확정 필요)
 */
export const AI_DENSITY_OPTIONS: readonly { value: AiDensity; label: string; guide: string }[] = [
  { value: 'RELAXED', label: '여유', guide: '여유: 하루에 장소 3곳씩 일정에 들어가요.' },
  { value: 'NORMAL', label: '보통', guide: '보통: 하루에 장소 4~5곳씩 일정에 들어가요.' },
  { value: 'PACKED', label: '알참', guide: '알참: 하루에 장소 6곳 이상 일정에 들어가요.' },
];

/**
 * 도착·출발·숙소로 고른 장소 (공통 장소 형식 PLC-01-02에서 필요한 칸만).
 * 장소 검색(PLC-01-01)으로만 고르고, 장소 ID·이름·좌표가 모두 있는 장소만 담는다(위치가 확인된 장소만)
 */
export interface AiPlace {
  provider: 'KAKAO' | 'GOOGLE';
  placeId: string;
  placeName: string;
  address: string | null;
  lat: number;
  lng: number;
  category: PlaceCategory | null;
}

/**
 * 이번 추천에만 쓰는 조건. 시각은 현지 24시간 "HH:mm"(5분 단위).
 * 첫날 도착 장소·시각은 필수. 마지막 날 출발 장소·시각과 숙소는 비워 둘 수 있다(선택).
 * 도착 장소·시각은 창을 열 때 비어 있고(null), [추천받기]를 누를 때 검사한다
 */
export interface AiCondition {
  travelMode: TravelMode; // 이번 추천에만 사용. 여행의 기본 이동수단(RTE-01-01)은 바꾸지 않음
  density: AiDensity;
  activityStart: string;
  activityEnd: string;
  arrivalPlace: AiPlace | null;
  arrivalTime: string | null;
  departurePlace: AiPlace | null;
  departureTime: string | null;
  lodgingPlace: AiPlace | null; // 날짜별 숙소는 후속
}

/** 창을 열 때의 기본값: 밀도 보통, 활동시간 09:00~22:00(B 일정 화면 기준과 같은 값), 이동수단은 여행 값 */
export function defaultAiCondition(travelMode: TravelMode): AiCondition {
  return {
    travelMode,
    density: 'NORMAL',
    activityStart: ACTIVITY_START,
    activityEnd: ACTIVITY_END,
    arrivalPlace: null,
    arrivalTime: null,
    departurePlace: null,
    departureTime: null,
    lodgingPlace: null,
  };
}

/** 칸 아래 오류 문구 (기능정의서 AIT-01-01 '예외·오류 안내 문구') */
export const AI_CONDITION_ERROR = {
  activity: '활동 종료 시각은 시작 시각보다 늦어야 해요.',
  arrival: '첫날 도착 시각이 활동 종료 시각보다 늦어요.',
  departure: '출발 시각이 활동 시작 시각보다 빨라요.',
  /** 당일치기(1일) 여행에서 도착이 출발보다 늦거나 같을 때. 정의서에 문구가 없어 같은 형식으로 썼다(확정 필요) */
  sameDay: '출발 시각은 도착 시각보다 늦어야 해요.',
  /** 첫날 도착 장소·시각 중 하나라도 비었을 때 (Figma 12/04 변경 목록 6번) */
  arrivalRequired: '첫날 도착 장소와 시각을 입력해 주세요.',
} as const;

/** arrival = 첫날 도착 시각 순서 오류, arrivalRequired = 첫날 도착 장소·시각 빈칸 (문구 한 줄) */
export type AiConditionField = 'activity' | 'arrival' | 'arrivalRequired' | 'departure';
export type AiConditionErrors = Partial<Record<AiConditionField, string>>;

/**
 * AIT-01-01 검증 규칙. 오류가 없으면 빈 객체.
 * - 첫날 도착 장소·시각은 필수 (하나라도 비면 "첫날 도착 장소와 시각을 입력해 주세요." 한 줄)
 * - 활동시간: 시작 < 종료
 * - 첫날 도착 시각 < 활동 종료 시각
 * - 마지막 날 출발 시각 > 활동 시작 시각
 * - 당일치기(1일): 도착 시각 < 출발 시각
 * (5분 단위는 선택 목록으로만 고르게 해서 따로 검사하지 않는다)
 */
export function validateAiCondition(condition: AiCondition, dayCount: number): AiConditionErrors {
  const errors: AiConditionErrors = {};
  if (minutesOf(condition.activityStart) >= minutesOf(condition.activityEnd)) {
    errors.activity = AI_CONDITION_ERROR.activity;
  }
  if (condition.arrivalPlace === null || condition.arrivalTime === null) {
    errors.arrivalRequired = AI_CONDITION_ERROR.arrivalRequired;
  }
  if (condition.arrivalTime !== null && minutesOf(condition.arrivalTime) >= minutesOf(condition.activityEnd)) {
    errors.arrival = AI_CONDITION_ERROR.arrival;
  }
  if (condition.departureTime !== null && minutesOf(condition.departureTime) <= minutesOf(condition.activityStart)) {
    errors.departure = AI_CONDITION_ERROR.departure;
  } else if (
    dayCount === 1 &&
    condition.arrivalTime !== null &&
    condition.departureTime !== null &&
    minutesOf(condition.arrivalTime) >= minutesOf(condition.departureTime)
  ) {
    errors.departure = AI_CONDITION_ERROR.sameDay;
  }
  return errors;
}

/** 조회 참여자(VIEWER)는 조건을 볼 수만 있다. 수정·추천 요청은 소유자·편집 참여자(D01) */
export function canRequestAi(role: 'OWNER' | 'EDITOR' | 'VIEWER'): boolean {
  return role === 'OWNER' || role === 'EDITOR';
}

// ===== 시각 선택 목록 [오전/오후] · 시(01~12) · 분(00·05...55) =====

export type Meridiem = 'AM' | 'PM';

/** 선택 목록 세 칸. 비어 있는 칸은 '' (선택 안 함) */
export interface TimeParts {
  meridiem: Meridiem | '';
  hour: string; // "01"~"12" 또는 ''
  minute: string; // "00"~"55"(5분 단위) 또는 ''
}

export const HOUR_OPTIONS: readonly string[] = Array.from({ length: 12 }, (_, i) => String(i + 1).padStart(2, '0'));
export const MINUTE_OPTIONS: readonly string[] = Array.from({ length: 12 }, (_, i) => String(i * 5).padStart(2, '0'));

/** "HH:mm"(24시간) -> 세 칸. 자정 00:30 = 오전 12:30, 정오 12:00 = 오후 12:00 */
export function toTimeParts(hhmm: string | null): TimeParts {
  if (hhmm === null || !/^\d{2}:\d{2}$/.test(hhmm)) return { meridiem: '', hour: '', minute: '' };
  const hour24 = Number(hhmm.slice(0, 2));
  const hour12 = hour24 % 12 === 0 ? 12 : hour24 % 12;
  return { meridiem: hour24 < 12 ? 'AM' : 'PM', hour: String(hour12).padStart(2, '0'), minute: hhmm.slice(3, 5) };
}

/** 세 칸 -> "HH:mm"(24시간). 한 칸이라도 비어 있으면 null */
export function fromTimeParts(parts: TimeParts): string | null {
  if (parts.meridiem === '' || parts.hour === '' || parts.minute === '') return null;
  const hour24 = (Number(parts.hour) % 12) + (parts.meridiem === 'PM' ? 12 : 0);
  return `${String(hour24).padStart(2, '0')}:${parts.minute}`;
}

function minutesOf(hhmm: string): number {
  return Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
}

// ===== 추천안 (AIT-02-02, contracts/ai.yaml AiPlanResponse) =====

/** 결과 상태: 추천 완료 / 확인 필요(경고 확인 후 적용) / 검토 필요(적용 불가) */
export type AiPlanStatus = 'DONE' | 'NEEDS_CONFIRM' | 'NEEDS_REVIEW';

/** 경고: 영업시간 미확인(확인 필요) / 이동시간 미확인·고정 충돌·필수 누락(검토 필요) */
export type AiWarningType = 'OPENING_HOURS_UNKNOWN' | 'TRAVEL_UNCONFIRMED' | 'PIN_CONFLICT' | 'REQUIRED_UNPLACED';

/** 공동 후보 장소 (B 후보 목록과 같은 값). 해외(구글)는 placeName·address·category가 null -> 후보 카드처럼 채운다 */
export interface AiPlanPlace {
  candidateId: number;
  provider: 'KAKAO' | 'GOOGLE';
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number | null;
  lng: number | null;
  category: PlaceCategory | null;
  required: boolean;
}

/** 추천 시간표의 방문 하나 (그날 시간순) */
export interface AiPlannedVisit {
  visitId: number | null; // 다시 쓰는 기존 방문 항목. 새로 넣는 장소면 null
  startTime: string; // "HH:mm"
  stayMinutes: number;
  pinType: PinType; // 고정 항목만 '고정'으로 표시
  travelMinutes: number | null; // 앞 장소(그날 첫 방문이면 도착 장소·숙소)에서 오는 이동시간. 앞 장소가 없으면 null
  travelConfirmed: boolean; // false = 직선거리 추정값('이동시간 미확인', '추정')
  place: AiPlanPlace;
}

export interface AiPlanDay {
  dayNo: number;
  date: string; // "2026-12-21"
  visits: AiPlannedVisit[];
}

export interface AiPlanWarning {
  type: AiWarningType;
  dayNo: number | null;
  candidateId: number | null;
  visitId: number | null;
}

export interface AiPlanResponse {
  status: AiPlanStatus;
  travelMode: TravelMode; // 이번 추천에 쓴 이동수단
  days: AiPlanDay[]; // 여행 날짜 전부
  unplacedPlaces: AiPlanPlace[]; // 일정에 넣지 못한 장소 (미리보기에는 표시하지 않음, 후보에 그대로 남음)
  warnings: AiPlanWarning[];
  requiredMissing: number;
  travelTotal: { defaultOrderMinutes: number; recommendedOrderMinutes: number };
  baseline: { visitId: number; version: number }[]; // 생성 기준 상태 (적용 때 그대로 보냄)
  repeatVisitsRemoved: number; // 같은 장소를 여러 번 넣은 방문 중 추천안에서 빠진 수 (적용하면 일정에서 삭제)
}

/** 추천 적용 입력값. 추천안은 받은 그대로 다시 보낸다 */
export interface AiApplyRequest {
  requestKey: string; // 추천안 하나에 한 번 만든 값. [다시 시도]도 같은 값 -> 두 번 적용되지 않음
  confirmed: boolean; // '확인 필요'의 "위 내용을 확인했어요" 체크
  plan: AiPlanResponse;
}

/**
 * AIT-01-01 [추천받기] -> AIT-02 추천안. 화면을 닫으면 signal로 요청을 버린다(AIT-07-01, 결과를 저장하지 않음).
 * requestKey는 요청마다 새로 만든다([다시 시도]도 새 값). 같은 값은 서버가 한 번만 처리하고, 생성 중 단계 물음에도 쓴다.
 * 실패 code: INVALID_INPUT(400, fieldErrors) · EDIT_PERMISSION_DENIED(403) · AI_NO_CANDIDATES · DUPLICATE_REQUEST(409) ·
 *           AI_REQUEST_TOO_SOON(429, retryAfterSeconds) · AI_PREPARE_FAILED · AI_RECOMMEND_FAILED(500)
 */
export function requestAiPlan(
  tripId: number,
  requestKey: string,
  condition: AiCondition,
  signal?: AbortSignal,
): Promise<AiPlanResponse> {
  return api.post<AiPlanResponse>(`/api/trips/${tripId}/ai/recommendations`, { requestKey, condition }, signal);
}

/** AIT-07-01 생성 중 단계: 후보 장소 확인 중 -> 이동시간 확인 중 -> 시간표 만드는 중 */
export type AiProgressStep = 'CANDIDATES' | 'TRAVEL' | 'SCHEDULE';

/**
 * AIT-07-01 생성 중 지금 단계. 추천 요청을 기다리는 동안 1초마다 묻는다.
 * 내 요청이 처리 중이 아니면(끝났거나 아직 시작 전) step = null
 */
export function getAiProgress(
  tripId: number,
  requestKey: string,
  signal?: AbortSignal,
): Promise<{ step: AiProgressStep | null }> {
  return api.get<{ step: AiProgressStep | null }>(
    `/api/trips/${tripId}/ai/recommendations/progress`,
    { requestKey },
    signal,
  );
}

/**
 * AIT-06-01 [일정에 적용하기]. 성공하면 적용한 뒤의 여행 전체 시간표(B 일정 저장 응답과 같음).
 * 실패 code: AI_PLAN_OUTDATED · AI_ALREADY_APPLIED · AI_REQUIRED_MISSING(fieldErrors) · AI_TRAVEL_UNCONFIRMED ·
 *           AI_PIN_CONFLICT (409) / AI_EDIT_PERMISSION_CHANGED(403) / AI_APPLY_FAILED(500) / RESOURCE_NOT_ACCESSIBLE(404)
 */
export function applyAiPlan(tripId: number, request: AiApplyRequest): Promise<TimetableResponse> {
  return api.post<TimetableResponse>(`/api/trips/${tripId}/ai/apply`, request);
}

// ===== 미리보기·적용 문구 (기능정의서 AIT-05-01·06-01·07-01 그대로, 아니면 확정 필요 표시) =====

export const AI_STATUS_LABEL: Record<AiPlanStatus, string> = {
  DONE: '추천 완료',
  NEEDS_CONFIRM: '확인 필요',
  NEEDS_REVIEW: '검토 필요',
};

/** AIT-07-01 생성 중 진행 문구 "후보 장소 확인 중 -> 이동시간 확인 중 -> 시간표 만드는 중" (현재 단계 강조) */
export const AI_PROGRESS_STEPS: readonly { step: AiProgressStep; label: string }[] = [
  { step: 'CANDIDATES', label: '후보 장소 확인 중' },
  { step: 'TRAVEL', label: '이동시간 확인 중' },
  { step: 'SCHEDULE', label: '시간표 만드는 중' },
];

/** AIT-07-01 같은 회원의 재요청 간격(초). 서버도 같은 값으로 다시 검사한다 */
export const AI_REQUEST_INTERVAL_SECONDS = 60;

/** AIT-07-01 1분 안에 다시 요청(서버가 막음): "1분에 한 번만 추천받을 수 있어요. n초 뒤에 다시 시도해 주세요." */
export function tooSoonText(seconds: number): string {
  return `1분에 한 번만 추천받을 수 있어요. ${seconds}초 뒤에 다시 시도해 주세요.`;
}

/** AIT-07-01 1분이 지나지 않았을 때 [추천받기] 아래 (1초마다 줄어듦): "n초 뒤에 다시 추천받을 수 있어요" */
export function waitText(seconds: number): string {
  return `${seconds}초 뒤에 다시 추천받을 수 있어요`;
}

export const AI_TEXT = {
  failed: '추천을 만들지 못했어요. 기존 일정은 그대로예요.', // AIT-07-01 알 수 없는 오류
  reviewTravel: '이동시간을 확인하지 못한 구간이 있어 적용할 수 없어요.',
  reviewPin: '고정 일정과 겹쳐 적용할 수 없어요.',
  confirmCheck: '위 내용을 확인했어요',
  changedByOthers: '다른 참여자가 일정을 바꿨어요. 이 추천은 바뀌기 전 일정으로 만들었어요.',
  applied: '일정에 적용 완료',
  applying: '적용 중...',
  applyFailed: '추천 일정을 적용하지 못했어요. 기존 일정은 그대로예요.',
  placeFailed: '장소 정보를 불러오지 못했어요.', // PLC-05-02 구글 장소 이름을 받지 못함
  travelUnknown: '이동시간 미확인',
  estimated: '추정',
  pinned: '고정',
  hoursUnknown: '영업시간 미확인',
  // 확정 필요(정의서에 없음): 미리보기·비교 창 제목, 비교 칸 제목, 빈 날 문구
  previewTitle: 'AI 추천 일정',
  compareTitle: '추천안 비교',
  compareBefore: '원래 일정',
  compareAfter: 'AI 추천 일정',
  emptyDay: '이 날은 일정이 없어요.',
  // 비교 화면 [목록 | 지도] (AIT-05-01 v37, 12/4 결정 Figma C-12)
  viewList: '목록',
  viewMap: '지도',
  newPlace: '새 장소',
  timeChanged: '시간 변경',
  removed: '빠짐',
  compareLegend: '파란 테두리 = 바뀐 장소 · 흐린 줄 = 추천안에서 빠진 장소 · 테두리 없음 = 그대로', // [목록] 범례 (Figma C-12 문구)
  compareMapLegend: '회색 점선 = 원래 경로 · 파란 실선 = AI 추천 경로', // [지도] 선 범례 (정의서 v37 '원래 경로 회색 점선·추천 경로 파란 실선 + 범례')
} as const;

/**
 * 같은 장소를 여러 번 넣은 방문이 추천안에서 빠질 때 미리보기 위쪽 안내 (적용하면 일정에서 삭제되므로 미리 알림).
 * 정의서에 없는 문구(B 하영 제안, 확정 필요)
 */
export function repeatRemovedText(count: number): string {
  return `같은 장소를 여러 번 넣은 방문 ${count}개는 빠져요.`;
}

/** "필수 방문 n곳이 빠져 있어 적용할 수 없어요." */
export function reviewRequiredText(count: number): string {
  return `필수 방문 ${count}곳이 빠져 있어 적용할 수 없어요.`;
}

/** "영업시간을 확인하지 못한 장소가 n곳 있어요. 방문 전에 직접 확인해 주세요." */
export function hoursUnknownText(count: number): string {
  return `영업시간을 확인하지 못한 장소가 ${count}곳 있어요. 방문 전에 직접 확인해 주세요.`;
}

/**
 * 기본 순서 대비 총 이동시간 변화. 정의서 예시는 줄었을 때("이동시간 35분 줄었어요")뿐이라
 * 늘었을 때·같을 때 문구는 같은 형식으로 썼다(확정 필요)
 */
export function travelChangeText(total: AiPlanResponse['travelTotal']): string {
  const saved = total.defaultOrderMinutes - total.recommendedOrderMinutes;
  if (saved > 0) return `이동시간 ${saved}분 줄었어요`;
  if (saved < 0) return `이동시간 ${-saved}분 늘었어요`;
  return '이동시간은 기본 순서와 같아요';
}

/** 검토 필요 사유 (적용 버튼 비활성과 함께 보임). 정의서 순서: 필수 누락 · 이동시간 미확인 · 고정 충돌 */
export function reviewReasons(plan: AiPlanResponse): string[] {
  const types = new Set(plan.warnings.map((warning) => warning.type));
  const reasons: string[] = [];
  if (types.has('REQUIRED_UNPLACED') || plan.requiredMissing > 0) {
    const count = plan.requiredMissing > 0 ? plan.requiredMissing : plan.warnings.filter((w) => w.type === 'REQUIRED_UNPLACED').length;
    reasons.push(reviewRequiredText(count));
  }
  const travelUnconfirmed = plan.days.some((day) =>
    day.visits.some((visit) => visit.travelMinutes !== null && !visit.travelConfirmed),
  );
  if (types.has('TRAVEL_UNCONFIRMED') || travelUnconfirmed) reasons.push(AI_TEXT.reviewTravel);
  if (types.has('PIN_CONFLICT')) reasons.push(AI_TEXT.reviewPin);
  return reasons;
}

/** 영업시간 미확인 장소 수 (같은 장소는 한 번) */
export function hoursUnknownCount(plan: AiPlanResponse): number {
  return new Set(
    plan.warnings.filter((warning) => warning.type === 'OPENING_HOURS_UNKNOWN').map((warning) => warning.candidateId),
  ).size;
}

/** 영업시간 미확인 경고가 있는 후보 (카드에 '영업시간 미확인' 표시) */
export function hoursUnknownCandidates(plan: AiPlanResponse): Set<number> {
  const ids = new Set<number>();
  plan.warnings.forEach((warning) => {
    if (warning.type === 'OPENING_HOURS_UNKNOWN' && warning.candidateId !== null) ids.add(warning.candidateId);
  });
  return ids;
}

/**
 * [일정에 적용하기]를 누를 수 있는지 (AIT-05-01 결과 상태별 버튼).
 * 추천 완료: 활성 / 확인 필요: 체크하면 활성 / 검토 필요: 비활성. 다른 참여자가 일정을 바꿨으면 비활성
 */
export function canApplyPlan(plan: AiPlanResponse, confirmed: boolean, changedByOthers: boolean): boolean {
  if (changedByOthers || plan.status === 'NEEDS_REVIEW' || reviewReasons(plan).length > 0) return false;
  return plan.status === 'DONE' && plan.warnings.length === 0 ? true : confirmed;
}

/** 확인 체크가 필요한 추천안인지 (확인 필요, 또는 완료여도 영업시간 경고가 있으면) */
export function needsConfirm(plan: AiPlanResponse): boolean {
  return plan.status === 'NEEDS_CONFIRM' || hoursUnknownCount(plan) > 0;
}

/** 위쪽 '사용한 조건 요약' 한 줄. 형식은 정의서에 없어 확정 필요. 예: "대중교통+도보 · 보통 · 오전 09:00~오후 10:00 · 숙소 OO호텔" */
export function conditionSummary(condition: AiCondition): string {
  const mode = TRAVEL_MODE_TEXT.options.find((option) => option.mode === condition.travelMode)?.label ?? '';
  const density = AI_DENSITY_OPTIONS.find((option) => option.value === condition.density)?.label ?? '';
  const parts = [mode, density, `${formatTime(condition.activityStart)}~${formatTime(condition.activityEnd)}`];
  if (condition.lodgingPlace) parts.push(`숙소 ${condition.lodgingPlace.placeName}`);
  return parts.filter(Boolean).join(' · ');
}

// ===== 적용 실패 안내 (AIT-06-01 '실패: 미리보기 위쪽에 안내, 기존 일정은 그대로') =====

/**
 * 적용 실패를 미리보기 위쪽 안내로.
 * action: 'recommend' = [다시 추천](조건 창) / 'retry' = [다시 시도](같은 요청 식별값) / null = 버튼 없음
 * blocked: 이 추천안으로는 다시 적용할 수 없음([일정에 적용하기] 비활성)
 */
export interface AiApplyFailure {
  message: string;
  action: 'recommend' | 'retry' | null;
  blocked: boolean;
}

export function applyFailure(error: unknown): AiApplyFailure {
  if (!(error instanceof ApiError) || error.status === 0 || error.code === null) {
    return { message: AI_TEXT.applyFailed, action: 'retry', blocked: false };
  }
  switch (error.code) {
    case 'AI_PLAN_OUTDATED':
      return { message: error.message, action: 'recommend', blocked: true };
    case 'AI_REQUIRED_MISSING':
      // 서버 문구의 n은 문제 항목(fieldErrors) 수로 바꾼다
      return { message: reviewRequiredText(Math.max(error.fieldErrors.length, 1)), action: 'recommend', blocked: true };
    case 'AI_APPLY_FAILED':
    case 'INTERNAL_SERVER_ERROR':
      return { message: AI_TEXT.applyFailed, action: 'retry', blocked: false };
    default:
      // 이미 적용함·권한 바뀜·이동시간 미확인·고정 충돌·여행에 들어갈 수 없음: 서버 문구 그대로
      return { message: error.message || AI_TEXT.applyFailed, action: null, blocked: true };
  }
}

// ===== 미리보기·비교 카드 한 줄 =====

/** 시간표 카드 한 장 (미리보기 추천 일정·비교의 원래 일정이 같은 모양으로 쓴다) */
export interface AiVisitRow {
  key: string;
  order: number; // 그날 순서 번호 = 지도 핀 번호
  startTime: string;
  stayMinutes: number;
  placeName: string | null; // 구글 장소 이름을 받는 중이거나 받지 못했으면 null
  placeFailed: boolean;
  category: PlaceCategory | null;
  pinned: boolean; // '고정' 표시
  hoursUnknown: boolean; // '영업시간 미확인' 표시
  travelText: string | null; // 앞 장소에서 오는 이동 (없으면 null)
  travelUnknown: boolean; // 이동시간 미확인(추정)
  /** 비교 화면에서만: NEW = 그날 원래 일정에 없던 장소, TIME = 시간 변경, REMOVED = 그날 추천에서 빠진 장소 */
  change?: CompareChange;
}

export type CompareChange = 'NEW' | 'TIME' | 'REMOVED';

/**
 * 비교 화면 바뀐 내용 표시 (AIT-05-01 v37). 다른 일차로 옮긴 장소도 일차별로 판단한다.
 * - 추천 쪽: 그날 원래 일정에 없는 장소 = NEW, 있는데 시작 시각이 다르면 = TIME
 * - 원래 쪽: 그날 추천에 없는 장소 = REMOVED
 * 같은 장소는 공동 후보 ID(candidateId)로 맞춘다
 */
export function markCompareChanges(
  originalDay: TimetableDay | null,
  planDay: AiPlanDay | null,
  originalRows: AiVisitRow[],
  recommendedRows: AiVisitRow[],
): { original: AiVisitRow[]; recommended: AiVisitRow[] } {
  const originalVisits = originalDay?.visits ?? [];
  const planVisits = planDay?.visits ?? [];
  const originalStart = new Map<number, string[]>();
  originalVisits.forEach((visit) => {
    originalStart.set(visit.candidateId, [...(originalStart.get(visit.candidateId) ?? []), visit.startTime]);
  });
  const planIds = new Set(planVisits.map((visit) => visit.place.candidateId));
  return {
    original: originalRows.map((row, index) => {
      const visit = originalVisits[index];
      return visit && !planIds.has(visit.candidateId) ? { ...row, change: 'REMOVED' as const } : row;
    }),
    recommended: recommendedRows.map((row, index) => {
      const visit = planVisits[index];
      if (!visit) return row;
      const starts = originalStart.get(visit.place.candidateId);
      if (!starts) return { ...row, change: 'NEW' as const };
      if (!starts.includes(visit.startTime)) return { ...row, change: 'TIME' as const };
      return row;
    }),
  };
}

/** 구글 장소처럼 이름이 없는 장소: 받아 온 이름·카테고리 */
export function loadedPlace(
  place: { candidateId: number; placeName: string | null; category: PlaceCategory | null },
  names: Map<number, PlaceNameLoad>,
): { placeName: string | null; placeFailed: boolean; category: PlaceCategory | null } {
  if (place.placeName) return { placeName: place.placeName, placeFailed: false, category: place.category };
  const load = names.get(place.candidateId);
  if (load?.status === 'loaded') return { placeName: load.placeName, placeFailed: false, category: load.category };
  return { placeName: null, placeFailed: load?.status === 'failed', category: place.category };
}

/**
 * 추천 일정 하루 -> 카드 목록. 이동은 "이동 12분", 추정값이면 "이동시간 미확인 · 추정 15분"
 * (이동수단 이름 없이 '이동'으로 쓴 것과 '추정' 위치는 확정 필요)
 */
export function planRows(day: AiPlanDay, names: Map<number, PlaceNameLoad>, hoursUnknown: Set<number>): AiVisitRow[] {
  return day.visits.map((visit, index) => {
    let travelText: string | null = null;
    if (visit.travelMinutes !== null) {
      travelText = visit.travelConfirmed
        ? `이동 ${visit.travelMinutes}분`
        : `${AI_TEXT.travelUnknown} · ${AI_TEXT.estimated} ${visit.travelMinutes}분`;
    }
    return {
      key: `${day.dayNo}-${index}`,
      order: index + 1,
      startTime: visit.startTime,
      stayMinutes: visit.stayMinutes,
      ...loadedPlace(visit.place, names),
      pinned: visit.pinType !== 'NONE',
      hoursUnknown: hoursUnknown.has(visit.place.candidateId),
      travelText,
      travelUnknown: visit.travelMinutes !== null && !visit.travelConfirmed,
    };
  });
}

/** 지금 일정 하루 -> 카드 목록 (비교의 원래 일정). 이동은 구간 한 줄 그대로(RTE-02-02) */
export function timetableRows(day: TimetableDay, names: Map<number, PlaceNameLoad>): AiVisitRow[] {
  return day.visits.map((visit, index) => {
    const segment = index > 0 ? (day.segments[index - 1] ?? null) : null;
    return {
      key: String(visit.visitId),
      order: index + 1,
      startTime: visit.startTime,
      stayMinutes: visit.stayMinutes,
      ...loadedPlace({ candidateId: visit.candidateId, placeName: visit.place.placeName, category: visit.place.category }, names),
      pinned: visit.pinType !== 'NONE',
      hoursUnknown: false,
      travelText: segment ? segmentLineText(segment) : null,
      travelUnknown: segment !== null && segment.status !== 'CONFIRMED',
    };
  });
}
