/*
 * AI 일정 추천 (AIT-01~07) 화면 쪽 약속과 도우미. 지금 있는 것: 추천 조건(AIT-01-01)의 모양·기본값·검사.
 * 추천 요청·미리보기·적용 호출 함수는 서버를 만들 때(2단계부터) 여기에 더한다.
 *
 * 조건은 저장하지 않는다(창을 열 때마다 기본값으로 시작, 다른 참여자와 공유하지 않음).
 * 서버도 같은 규칙으로 다시 검사한다(2단계). 여기 검사는 칸 아래 오류 문구를 바로 보여 주기 위한 것이다.
 */
import type { PlaceCategory } from '../../place/api/placeApi';
import { ACTIVITY_END, ACTIVITY_START } from '../../schedule/api/scheduleApi';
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
 * 첫날 도착·마지막 날 출발은 장소와 시각을 각각 비워 둘 수 있다(선택)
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
} as const;

export type AiConditionField = 'activity' | 'arrival' | 'departure';
export type AiConditionErrors = Partial<Record<AiConditionField, string>>;

/**
 * AIT-01-01 검증 규칙. 오류가 없으면 빈 객체.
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
