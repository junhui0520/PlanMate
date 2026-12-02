/*
 * 일정·공동 후보·메모 서버 호출. 약속: contracts/schedule.yaml
 * - 공동 후보(PLC-05-01·02·03)
 * - 시간표 조회(SCH-01-01)·일정 저장(SCH-06-01: 추가·삭제·순서·수정·고정·메모를 모두 같은 저장으로)
 * 가짜 데이터(USE_MOCK, trip/api/tripApi.ts)일 때는 trip/mockData.ts의 가짜 후보·시간표를 쓴다.
 */
import { api } from '../../../shared/api/client';
import type { PlaceCategory } from '../../place/api/placeApi';
import type { RouteSegmentInfo } from '../../route/api/routeApi';
import { USE_MOCK } from '../../trip/api/tripApi';
import {
  mockAddCandidate,
  mockDeleteCandidate,
  mockGetCandidatePlaces,
  mockGetCandidates,
  mockGetTimetable,
  mockRefreshSegment,
  mockSaveSchedule,
  mockSetCandidateRequired,
} from '../../trip/mockData';

/** 후보 지도 제공자 (여행 도시와 같음: 국내 KAKAO, 해외 GOOGLE) */
export type CandidateProvider = 'KAKAO' | 'GOOGLE';

/**
 * PLC-05-02 후보 카드 한 장.
 * 구글 장소는 이름·주소·카테고리를 저장하지 않아(11/30 결정) 목록에서는 null이다.
 * 보이는 카드만 getCandidatePlaces로 다시 받는다. 그 응답에서도 null이면 받아 오지 못한 것.
 */
export interface CandidateResponse {
  candidateId: number;
  provider: CandidateProvider;
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number | null;
  lng: number | null;
  category: PlaceCategory | null;
  required: boolean; // 필수 방문 (장소명 앞 채운 별)
  addedBy: number | null; // 추가한 사람 회원 ID. 탈퇴 등으로 비면 null
  addedByNickname: string | null; // 추가한 사람 닉네임("지은 추가"). null이면 "탈퇴한 회원 추가"
  scheduled: boolean; // 이 후보로 만든 일정이 시간표에 있는지. false면 장소명 옆 "일정 없음"
}

/** PLC-05-01 후보 추가 입력값: C 검색 결과의 공통 장소 형식 그대로 */
export interface CandidateAddRequest {
  provider: CandidateProvider;
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number;
  lng: number;
  category: PlaceCategory | null;
}

/** 한 번에 장소 정보를 받을 수 있는 최대 후보 수 (서버·C와 같음) */
export const MAX_PLACE_LOOKUP = 100;

/** PLC-05-02 후보 목록 (후보 ID 내림차순, 새 후보가 맨 위) */
export function getCandidates(tripId: number): Promise<CandidateResponse[]> {
  if (USE_MOCK) return mockGetCandidates(tripId);
  return api.get<CandidateResponse[]>(`/api/trips/${tripId}/candidates`);
}

/** PLC-05-02 보이는 카드의 장소 정보 (넘긴 순서대로, 최대 100개). 구글에서 못 받은 후보는 placeName이 null */
export function getCandidatePlaces(tripId: number, candidateIds: number[]): Promise<CandidateResponse[]> {
  if (USE_MOCK) return mockGetCandidatePlaces(tripId, candidateIds);
  return api.get<CandidateResponse[]>(`/api/trips/${tripId}/candidates/places`, { candidateIds: candidateIds.join(',') });
}

/**
 * PLC-05-01 후보 추가. 만든 후보를 돌려준다(구글 장소는 placeName이 null -> 화면이 검색 결과 이름을 그대로 씀).
 * 중복이면 ApiError(code = 'CANDIDATE_DUPLICATE', 409), 100개면 'CANDIDATE_LIMIT_EXCEEDED'(409)
 */
export function addCandidate(tripId: number, request: CandidateAddRequest): Promise<CandidateResponse> {
  if (USE_MOCK) return mockAddCandidate(tripId, request);
  return api.post<CandidateResponse>(`/api/trips/${tripId}/candidates`, request);
}

/** PLC-05-01 후보 삭제. 시간표에 일정이 있으면 ApiError(code = 'CANDIDATE_IN_SCHEDULE', 409) */
export function deleteCandidate(tripId: number, candidateId: number): Promise<void> {
  if (USE_MOCK) return mockDeleteCandidate(tripId, candidateId);
  return api.delete<void>(`/api/trips/${tripId}/candidates/${candidateId}`);
}

/** PLC-05-03 필수 방문 표시(true)·해제(false) */
export function setCandidateRequired(tripId: number, candidateId: number, required: boolean): Promise<void> {
  if (USE_MOCK) return mockSetCandidateRequired(tripId, candidateId, required);
  const path = `/api/trips/${tripId}/candidates/${candidateId}/required`;
  return required ? api.put<void>(path) : api.delete<void>(path);
}

// ===== SCH-01-01 시간표 · SCH-06-01 일정 저장 =====

/** 고정 상태 (SCH-04-02): 고정 안 함 / 날짜 고정 / 시간 고정(날짜 + 방문시간 + 체류시간) */
export type PinType = 'NONE' | 'DATE' | 'TIME';

/** 방문한 장소 = 그 방문의 공동 후보. 구글 장소는 placeName·address·category가 null(후보처럼 getCandidatePlaces로 채움) */
export interface VisitPlace {
  provider: CandidateProvider;
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number | null;
  lng: number | null;
  category: PlaceCategory | null;
  required: boolean; // 필수 방문 (지도 핀 별)
}

/** 메모 (SCH-05-01). "최종 수정 {updatedByNickname} · 14:05". 닉네임이 null이면(수정자 탈퇴) "탈퇴한 회원" */
export interface VisitMemo {
  content: string;
  updatedBy: number | null;
  updatedByNickname: string | null; // 마지막 수정자 닉네임. null이면 "탈퇴한 회원"
  updatedAt: string; // "2026-11-30T14:05:00" (서버 시각)
  version: number;
}

/** 방문 항목 하나 (시간표 카드 1장 = 지도 핀 1개) */
export interface VisitItem {
  visitId: number;
  candidateId: number;
  startTime: string; // "HH:mm" 현지 24시간
  stayMinutes: number;
  pinType: PinType;
  version: number;
  place: VisitPlace;
  memo: VisitMemo | null;
}

/** 일차 하나. 방문이 없으면 visits = [] ("이 날은 아직 일정이 없어요.") */
export interface TimetableDay {
  dayNo: number;
  date: string; // "2026-12-20"
  visits: VisitItem[]; // 방문시간 -> 추가된 순서. 목록 순서 = 순서 번호 = 지도 핀 번호
  /**
   * 구간 이동 정보 (C 공통 구간 형식, RTE-02-01). segments[i] = visits[i] -> visits[i+1] (방문 n개면 n-1개).
   * 새 구간·24시간 지난 구간은 status = 'CHECKING'으로 오고, 조회가 끝나면 ROUTE_SEGMENT 알림이 온다
   */
  segments: RouteSegmentInfo[];
}

/** SCH-01-01 여행 전체 시간표 */
export interface TimetableResponse {
  tripId: number;
  days: TimetableDay[];
}

/** 편집 동작 1건 (contracts/schedule.yaml ScheduleChange). 비운 칸은 지금 값 그대로 */
export type ScheduleChange =
  | { type: 'ADD'; candidateId: number; dayNo: number; startTime?: string; stayMinutes?: number } // 시간을 비우면 서버가 기본값
  | {
      type: 'UPDATE';
      visitId: number;
      dayNo?: number;
      startTime?: string;
      stayMinutes?: number;
      pinType?: PinType;
      releasePin?: boolean; // [풀고 저장]
    }
  | { type: 'DELETE'; visitId: number }
  | { type: 'MEMO_SAVE'; visitId: number; content: string }
  | { type: 'MEMO_DELETE'; visitId: number };

/** SCH-06-01 일정 저장 입력값 */
export interface ScheduleSaveRequest {
  requestKey: string; // 편집 동작마다 새로(newRequestKey), [다시 시도]는 같은 값
  changes: ScheduleChange[];
}

/** SCH-02-01 하루 방문 항목 최대 개수 */
export const MAX_VISITS_PER_DAY = 25;

/** 편집 동작 1번에 쓸 새 요청 식별값 */
export function newRequestKey(): string {
  return crypto.randomUUID();
}

/** COL-06-01 바뀐 항목 점: 내가 아직 읽지 않은 일정 변경 알림의 방문·후보 ID */
export interface ChangedMarksResponse {
  visitIds: number[];
  candidateIds: number[];
}

/** COL-06-01 바뀐 항목 점 (참여자 모두). 가짜 데이터에는 알림이 없어 빈 목록 */
export function getChangedMarks(tripId: number): Promise<ChangedMarksResponse> {
  if (USE_MOCK) return Promise.resolve({ visitIds: [], candidateIds: [] });
  return api.get<ChangedMarksResponse>(`/api/trips/${tripId}/schedule/changes`);
}

/**
 * SCH-01-01 여행 전체 시간표 (참여자 모두).
 * viewDayNo = 보고 있는 일차. 해외 여행만 넘긴다: 그 일차 구간만 서버가 구글 이동시간을 그때 받아 넣는다(저장 안 됨)
 */
export function getTimetable(tripId: number, viewDayNo?: number): Promise<TimetableResponse> {
  if (USE_MOCK) return mockGetTimetable(tripId);
  return api.get<TimetableResponse>(`/api/trips/${tripId}/schedule`, { dayNo: viewDayNo });
}

/**
 * SCH-06-01 일정 저장. 성공하면 저장한 뒤의 여행 전체 시간표.
 * 실패 code: SCHEDULE_INVALID(400, fieldErrors) · VISIT_PINNED(409, fieldErrors) · VISIT_ALREADY_DELETED(409)
 *           · SCHEDULE_EDIT_PERMISSION_CHANGED(403) · RESOURCE_NOT_ACCESSIBLE(404)
 */
export function saveSchedule(tripId: number, request: ScheduleSaveRequest): Promise<TimetableResponse> {
  if (USE_MOCK) return mockSaveSchedule(tripId, request);
  return api.post<TimetableResponse>(`/api/trips/${tripId}/schedule`, request);
}

/**
 * RTE-02-01 구간 [다시 조회] (소유자·편집 참여자). 그 방문 -> 같은 날 다음 방문 구간. 보통 'CHECKING'을 돌려준다.
 * 그사이 그 구간이 없어졌으면 ApiError(code = 'RESOURCE_NOT_ACCESSIBLE', 404) -> 시간표를 다시 받는다
 */
export function refreshSegment(tripId: number, fromVisitId: number): Promise<RouteSegmentInfo> {
  if (USE_MOCK) return mockRefreshSegment(tripId, fromVisitId);
  return api.post<RouteSegmentInfo>(`/api/trips/${tripId}/schedule/segments/${fromVisitId}/refresh`);
}

// ===== 시간표 도우미 (화면 여러 곳에서 같이 씀) =====

/** "HH:mm" + 분 -> 끝나는 시각 "HH:mm" (자정을 넘으면 다음날 시각) */
export function endTimeOf(startTime: string, stayMinutes: number): string {
  const total = Number(startTime.slice(0, 2)) * 60 + Number(startTime.slice(3, 5)) + stayMinutes;
  const minutes = total % (24 * 60);
  return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
}

/** 구글 장소 이름 받기 상태 (카카오 장소는 저장된 이름을 바로 씀) */
export type PlaceNameLoad =
  | { status: 'loading' }
  | { status: 'loaded'; placeName: string; category: PlaceCategory | null }
  | { status: 'failed' };

/** 방문 장소의 카테고리: 카카오는 저장값, 구글은 받아 온 값 */
export function visitPlaceCategory(visit: VisitItem, placeNames: Map<number, PlaceNameLoad>): PlaceCategory | null {
  if (visit.place.category) return visit.place.category;
  const load = placeNames.get(visit.candidateId);
  return load?.status === 'loaded' ? load.category : null;
}

/** 방문의 장소명: 카카오는 저장된 이름, 구글은 받아 온 이름(받는 중·실패면 null) */
export function visitPlaceName(visit: VisitItem, placeNames: Map<number, PlaceNameLoad>): string | null {
  if (visit.place.placeName) return visit.place.placeName;
  const load = placeNames.get(visit.candidateId);
  return load?.status === 'loaded' ? load.placeName : null;
}

// ===== SCH-04-01 경고 (저장하지 않고 화면에서 매번 계산) =====
// 경고는 저장을 막지 않는다. 같은 기준으로 시간표 카드·날짜 탭·수정 창에서 쓴다

/** 활동시간 기본값 (AI 조건은 저장하지 않으므로 늘 09:00~22:00, AIT-01-01) */
export const ACTIVITY_START = '09:00';
export const ACTIVITY_END = '22:00';

export type VisitWarningKind = 'OVERLAP' | 'TRAVEL_SHORT' | 'TRAVEL_UNKNOWN' | 'OUTSIDE_ACTIVITY' | 'MIDNIGHT';

export interface VisitWarning {
  kind: VisitWarningKind;
  message: string; // 마우스를 올리면 보이는 내용
}

/** 경고 계산에 쓰는 방문 한 개 (수정 창의 '바꾼 뒤' 모습도 같은 모양으로 넣는다) */
export interface WarningVisit {
  visitId: number;
  startTime: string;
  stayMinutes: number;
  placeName: string; // 겹침 문구에 쓰는 장소명
}

export const toMinutes = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
const toHhMm = (minutes: number) => {
  const m = ((minutes % 1440) + 1440) % 1440;
  return `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;
};
const formatClock = (minutes: number) => {
  const hhmm = toHhMm(minutes);
  const hour = Number(hhmm.slice(0, 2));
  return `${hour < 12 ? '오전' : '오후'} ${String(hour % 12 === 0 ? 12 : hour % 12).padStart(2, '0')}:${hhmm.slice(3)}`;
};

// 경고 문구 (기능정의서 SCH-04-01 그대로)
const MSG_OVERLAP = (start: number, end: number, name: string) =>
  `${formatClock(start)}~${formatClock(end)} '${name}'와 겹쳐요`;
const MSG_MIDNIGHT = (end: number) => `끝나는 시각이 자정을 넘어요(다음날 ${toHhMm(end)}).`;
const MSG_TRAVEL_UNKNOWN = '이동시간 미확인 - 충돌 여부를 확인할 수 없어요';
// 이동시간 부족·활동시간 초과 (12/01 A 확정, v35 반영)
const MSG_TRAVEL_SHORT = (name: string, minutes: number) => `'${name}'에서 오는 이동시간이 ${minutes}분 모자라요`;
const MSG_OUTSIDE_ACTIVITY = `활동시간(${formatClock(toMinutes(ACTIVITY_START))}~${formatClock(toMinutes(ACTIVITY_END))}) 밖이에요`;

/**
 * 그날 방문들의 경고 (방문 항목 ID -> 경고 목록). visits는 시간표 순서(방문시간 -> 추가 순서).
 * - 겹침: 두 항목의 [방문시간, 종료시각)이 1분 이상 겹침 (A 10:00~11:00, B 11:00 -> 겹침 아님 / 10:55 -> 겹침)
 * - 이동시간 부족: 앞 종료 + 조회된 이동시간 > 다음 방문시간 (확인된 구간만)
 * - 이동시간 미확인: 그 구간이 '미확인'이면 다음 항목에 표시 (충돌 없음으로 표시하지 않음). '경로 확인 중'은 표시 안 함
 * - 활동시간 초과: 항목 일부라도 09:00~22:00 밖
 * - 자정 넘김: 종료시각이 24:00를 넘음
 */
export function dayWarnings(visits: WarningVisit[], segments: RouteSegmentInfo[]): Map<number, VisitWarning[]> {
  const result = new Map<number, VisitWarning[]>();
  const add = (visitId: number, warning: VisitWarning) => {
    const list = result.get(visitId) ?? [];
    list.push(warning);
    result.set(visitId, list);
  };
  const range = (v: WarningVisit) => [toMinutes(v.startTime), toMinutes(v.startTime) + v.stayMinutes] as const;

  visits.forEach((visit, index) => {
    const [start, end] = range(visit);
    // 겹침 (서로 다른 모든 쌍)
    visits.forEach((other, otherIndex) => {
      if (otherIndex === index) return;
      const [otherStart, otherEnd] = range(other);
      if (Math.min(end, otherEnd) - Math.max(start, otherStart) >= 1) {
        add(visit.visitId, { kind: 'OVERLAP', message: MSG_OVERLAP(otherStart, otherEnd, other.placeName) });
      }
    });
    // 이동시간 (앞 항목 -> 이 항목 구간)
    const prev = visits[index - 1];
    if (prev) {
      const segment = segments.find((s) => s.fromVisitId === prev.visitId && s.toVisitId === visit.visitId);
      if (segment?.status === 'UNKNOWN') {
        add(visit.visitId, { kind: 'TRAVEL_UNKNOWN', message: MSG_TRAVEL_UNKNOWN });
      } else if (segment?.status === 'CONFIRMED' && segment.durationMin !== null) {
        const shortage = range(prev)[1] + segment.durationMin - start;
        if (shortage > 0) {
          add(visit.visitId, { kind: 'TRAVEL_SHORT', message: MSG_TRAVEL_SHORT(prev.placeName, shortage) });
        }
      }
    }
    // 활동시간·자정
    if (start < toMinutes(ACTIVITY_START) || end > toMinutes(ACTIVITY_END)) {
      add(visit.visitId, { kind: 'OUTSIDE_ACTIVITY', message: MSG_OUTSIDE_ACTIVITY });
    }
    if (end > 24 * 60) {
      add(visit.visitId, { kind: 'MIDNIGHT', message: MSG_MIDNIGHT(end) });
    }
  });
  return result;
}
